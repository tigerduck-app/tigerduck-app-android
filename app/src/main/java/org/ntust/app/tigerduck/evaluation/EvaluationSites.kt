package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.NtustSessionManager
import org.ntust.app.tigerduck.network.SsoLoginService
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/** Builds a student's [EvaluationSite] at the school, in the app's language as it is now. */
@Singleton
class EvaluationSites @Inject constructor(
    private val sessionManager: NtustSessionManager,
    private val sso: SsoLoginService,
    private val rules: EvaluationRulesStore,
    private val reports: EvaluationReports,
    private val memory: EvaluationMemory,
    private val prefs: AppPreferences,
) {
    fun site(studentId: String, password: String, signIn: SignIn): EvaluationSite = SchoolEvaluationSite(
        school = SchoolSession(
            client = sessionManager.client,
            sessionWarm = { sessionManager.cookiesValid },
            useLanguage = sessionManager::useLanguage,
            keepSitesChinese = sessionManager::keepSitesChinese,
            dropCookies = sessionManager::dropCookies,
            signIn = { service, id, password, wanted -> sso.ensureServiceLogin(service, id, password, wanted) },
        ),
        signIn = signIn,
        studentId = studentId,
        password = password,
        english = AppLanguageManager.isCourseApiEnglish(prefs.appLanguage),
        rules = rules,
        report = { kind, term, problems, page, etag -> reports.send(kind, term, problems, page, studentId, etag, signIn) },
        memory = memory,
        sleep = { delay(it) },
    )
}
