package org.ntust.app.tigerduck.push

/**
 * A request to the backend the push client made failed. [statusCode] is the HTTP status, where the
 * caller tells refusals from outages by it, and [retryAfterMs] what its `Retry-After` asks to
 * wait, which a 429 is asked again after no sooner (#928).
 */
class PushApiException(message: String, val statusCode: Int? = null, val retryAfterMs: Long? = null) : Exception(message)
