package org.ntust.app.tigerduck.push

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

class SettingsDocumentApiException(message: String) : Exception(message)

/**
 * A `/v3/settings/{namespace}` document as the server returns it: the body
 * of a successful GET or PUT, and also the `server` half of a 409 conflict
 * body. See `server/routes/settings_docs.py`'s `settings_document_to_dict`.
 *
 * [revision] is what a later [SettingsDocumentApiClient.write] passes back
 * as `baseRevision` to compare-and-swap on top of this exact state.
 */
data class SettingsDocumentEnvelope<T>(
    val document: T,
    val revision: Long,
)

/** Outcome of [SettingsDocumentApiClient.write]. */
sealed interface SettingsWriteResult<out T> {
    /** The PUT applied; the namespace is now at [revision]. */
    data class Written<T>(val revision: Long) : SettingsWriteResult<T>

    /**
     * The PUT was rejected: `baseRevision == null` and a document already
     * existed, or `baseRevision` no longer matched the server's current
     * revision. [server] is the winning state the 409 body carries
     * (`settings_docs.py`'s `_conflict_response`), so a caller can rebase
     * its change onto it and retry instead of silently losing the edit.
     */
    data class Conflict<T>(val server: SettingsDocumentEnvelope<T>) : SettingsWriteResult<T>

    /**
     * Nothing was sent: the caller's `isCurrent` guard turned false once the
     * request carried its bearer. See [SettingsDocumentApiClient.write].
     */
    data object Abandoned : SettingsWriteResult<Nothing>
}

/**
 * Client for the backend's per-namespace settings-document API
 * (`GET/PUT /v3/settings/{namespace}`) — see `server/routes/settings_docs.py`.
 * `T` is the caller's Gson type for that namespace's JSON shape, e.g.
 * [NotificationSettingsDocument] for the `"notification"` namespace.
 *
 * Mirrors [PushApiClient]'s request building, auth header and error
 * handling. Every DTO round-tripped through this client must be
 * `@SerializedName`-annotated field-by-field: `push` has no R8 keep rule,
 * so an unannotated field is silently null after release-build obfuscation.
 */
@Singleton
class SettingsDocumentApiClient @Inject constructor(
    baseClient: OkHttpClient,
    private val prefs: AppPreferences,
    private val authTokenManager: AuthTokenManager,
) {
    private val baseUrl: String
        get() = resolveAnnouncementEndpoint(prefs).url.trimEnd('/')
    private val gson = Gson()

    private val client = baseClient.newBuilder()
        .addInterceptor { chain ->
            val builder = chain.request().newBuilder()
                .header("Accept", "application/json")
            chain.proceed(builder.build())
        }
        .guardedBy(authTokenManager)
        .build()

    private val api = BackendServices(SettingsDocumentApi::class.java, client)

    /**
     * The Bearer Authorization header of a request of [signIn]'s, signing in
     * first when there is no session. Without one, or once [signIn] has ended,
     * it throws [org.ntust.app.tigerduck.auth.NotSignedInException] and the
     * request is not sent.
     */
    private suspend fun authHeader(signIn: SignIn): String = authTokenManager.requireAuthHeader(signIn)

    /** Reified convenience for [read] — see that overload for behaviour. */
    suspend inline fun <reified T> read(namespace: String, signIn: SignIn): SettingsDocumentEnvelope<T>? =
        read(namespace, signIn, T::class.java)

    /**
     * `GET /v3/settings/{namespace}`.
     *
     * Returns null on 404 — no document has been written for this user in
     * this namespace yet, which is the normal state for every user before
     * their first write to it (e.g. every pre-v2.1.0 user has never written
     * `live_activity`, and may never have written `notification` at all).
     *
     * [isCurrent] is asked as [write] asks it; false sends nothing and throws.
     */
    suspend fun <T> read(
        namespace: String, signIn: SignIn, type: Class<T>, isCurrent: () -> Boolean = { true },
    ): SettingsDocumentEnvelope<T>? =
        withContext(Dispatchers.IO) {
            val call = api.at(baseUrl).document(authHeader(signIn), namespace)
            if (!isCurrent()) throw SettingsDocumentApiException("read $namespace: no longer wanted")
            call.execute().use { response ->
                if (response.code == 404) return@use null
                val text = response.body.string()
                if (!response.isSuccessful) {
                    throw SettingsDocumentApiException(
                        "read $namespace failed: HTTP ${response.code} $text"
                    )
                }
                if (text.isBlank()) throw SettingsDocumentApiException("read $namespace: empty body")
                parseEnvelope(text, type, gson::fromJson)
            }
        }

    /** Reified convenience for [write] — see that overload for behaviour. */
    suspend inline fun <reified T> write(
        namespace: String,
        document: T,
        baseRevision: Long?,
        signIn: SignIn,
    ): SettingsWriteResult<T> = write(namespace, document, baseRevision, signIn, T::class.java)

    /**
     * `PUT /v3/settings/{namespace}` with body
     * `{"schema_version": 1, "document": document, "base_revision": baseRevision}`.
     *
     * [baseRevision] null means "create" — a 409 means the namespace already
     * has a document. Non-null means compare-and-swap against that revision
     * — a 409 means someone else wrote first. Either way a conflict comes
     * back as [SettingsWriteResult.Conflict] rather than a thrown exception:
     * it is an expected outcome the caller is meant to handle (rebase and
     * retry), not a transport failure.
     *
     * [isCurrent] is asked once the Authorization header is on the request,
     * with nothing left to suspend on before it is sent; false sends nothing
     * and returns [SettingsWriteResult.Abandoned]. Resolving that header can
     * refresh the token or run a full relogin with whichever credentials are
     * stored by the time it does, so a caller whose account may change
     * meanwhile needs its check here rather than before this call.
     */
    suspend fun <T> write(
        namespace: String,
        document: T,
        baseRevision: Long?,
        signIn: SignIn,
        type: Class<T>,
        isCurrent: () -> Boolean = { true },
    ): SettingsWriteResult<T> = withContext(Dispatchers.IO) {
        val body = settingsWriteBody(document as? JsonElement ?: gson.toJsonTree(document), baseRevision)
        val call = api.at(baseUrl).putDocument(authHeader(signIn), namespace, body)
        if (!isCurrent()) return@withContext SettingsWriteResult.Abandoned
        call.execute().use { response ->
            val text = response.body.string()
            if (response.code == 409) {
                if (text.isBlank()) throw SettingsDocumentApiException("write $namespace: empty conflict body")
                val serverJson = extractConflictServerJson(text, namespace)
                return@use SettingsWriteResult.Conflict(parseEnvelope(serverJson, type, gson::fromJson))
            }
            if (!response.isSuccessful) {
                throw SettingsDocumentApiException(
                    "write $namespace failed: HTTP ${response.code} $text"
                )
            }
            if (text.isBlank()) throw SettingsDocumentApiException("write $namespace: empty body")
            SettingsWriteResult.Written(parseEnvelope(text, type, gson::fromJson).revision)
        }
    }
}

/**
 * A write's body. As text of its own: Gson, as it writes the other requests' bodies, leaves out the
 * nulls [document] was read with, which another client may have put there.
 */
internal fun settingsWriteBody(document: JsonElement, baseRevision: Long?): RequestBody = JsonObject().apply {
    addProperty("schema_version", 1)
    add("document", document)
    baseRevision?.let { addProperty("base_revision", it) }
}.toString().toRequestBody("application/json".toMediaType())

/**
 * Parses `{..., "document": {...}, "revision": N, ...}` into [T] — the body-parsing
 * step shared by [SettingsDocumentApiClient.read] and [SettingsDocumentApiClient.write].
 * Top-level, rather than a private member, for the same reason [extractConflictServerJson]
 * below is `internal` rather than `private`: so a unit test can drive it directly without
 * constructing a full [SettingsDocumentApiClient] (see that function's KDoc for why that
 * can't be done on the plain JVM this module's tests run on).
 *
 * Takes [deserializeDocument] as a parameter — production callers pass `gson::fromJson` —
 * rather than a `Gson` instance, so a test can substitute a step that throws directly.
 * That indirection is required, not just convenient: [Gson] is `final`, so it can't be
 * subclassed to make `fromJson` throw something specific, and Gson's own
 * `Gson.fromJson(JsonReader, TypeToken)` internally does
 * `catch (e: IllegalStateException) { throw JsonSyntaxException(e) }` around the call to
 * the type adapter — and [CancellationException] **is** an `IllegalStateException`. A real
 * `Gson`, given a custom `TypeAdapter`/`JsonDeserializer` that throws
 * [CancellationException], rewraps it as `JsonSyntaxException` before it ever leaves
 * `fromJson`, taking the cancellation-preserving contract below out of play entirely.
 * Only bypassing `Gson` for the test — injecting the step itself — reaches that contract
 * with a real, unwrapped [CancellationException] the way a genuinely cancelled coroutine
 * would produce one.
 *
 * The catch here otherwise stays a broad `Exception` rather than narrowing to `JSONException`
 * the way [extractConflictServerJson] does: production's `deserializeDocument` is really
 * `gson::fromJson`, and that call's exception surface isn't the closed set its
 * `throws JsonSyntaxException` signature suggests. Beyond the `IllegalStateException` case
 * above, `Gson.fromJson(JsonReader, TypeToken)` lets a bare `ClassCastException` through
 * untouched when a type adapter returns the wrong type, and its reflective construction
 * path (`ConstructorConstructor`, `ReflectiveTypeAdapterFactory`) throws plain
 * `RuntimeException` on constructor/field-access failures that isn't itself an
 * `IllegalStateException` and so isn't wrapped either. A self-hosted backend (see
 * [SettingsDocumentApiClient]'s KDoc) sending a `document` shape that hits one of those
 * paths is reachable in normal use, so narrowing to `JSONException` plus `JsonSyntaxException`
 * would trade the cancellation bug below for a worse one: an unhandled crash instead of a
 * swallowed cancellation.
 *
 * What must not stay broad is [CancellationException] itself: [SettingsDocumentApiClient.read]
 * and [SettingsDocumentApiClient.write] both run inside `withContext`, and a coroutine
 * cancelled while this function is on the stack must unwind as a cancellation, not get
 * relabelled as a [SettingsDocumentApiException] — the same hazard [extractConflictServerJson]
 * was written to avoid. Hence the explicit rethrow before the catch-all.
 */
internal fun <T> parseEnvelope(
    text: String,
    type: Class<T>,
    deserializeDocument: (String, Class<T>) -> T,
): SettingsDocumentEnvelope<T> =
    try {
        val root = JSONObject(text)
        val document = deserializeDocument(root.getJSONObject("document").toString(), type)
            ?: throw SettingsDocumentApiException("settings document: null document")
        SettingsDocumentEnvelope(document = document, revision = root.getLong("revision"))
    } catch (e: SettingsDocumentApiException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw SettingsDocumentApiException("settings document: malformed response: ${e.message}")
    }

/**
 * Extracts the `"server"` object from a 409 write-conflict body — shape is
 * `{"error", "namespace", "server": {document, revision, ...}}`, see
 * `server/routes/settings_docs.py`'s `_conflict_response` — and returns it
 * as JSON text for [parseEnvelope] to decode.
 *
 * This app points at user-configured self-hosted backends (see
 * `ApiEndpointOverride.kt`), so a 409 body that isn't exactly
 * `{"server": {...}}` — a reverse proxy's own error page, a different
 * server build, or valid JSON simply missing the `server` key — is
 * reachable in normal use, not just a theoretical malformed response. It
 * must surface as [SettingsDocumentApiException], never a raw
 * [org.json.JSONException] that would sail straight past a caller's
 * `catch (e: SettingsDocumentApiException)` rebase-and-retry handler.
 *
 * `internal` rather than `private` solely so a unit test can exercise this
 * exact parsing without driving a whole [SettingsDocumentApiClient] through
 * a real network stack.
 */
internal fun extractConflictServerJson(text: String, namespace: String): String =
    try {
        JSONObject(text).getJSONObject("server").toString()
    } catch (e: JSONException) {
        throw SettingsDocumentApiException("write $namespace: malformed conflict body: ${e.message}")
    }
