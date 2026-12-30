package org.ntust.app.tigerduck.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.MailRoutes

/** What [MailRoutes.COMPOSE] takes. */
internal val mailComposeArguments = listOf(
    navArgument("mode") { type = NavType.StringType; defaultValue = ComposeMode.NEW.name },
    navArgument("folder") { type = NavType.StringType; defaultValue = "" },
    navArgument("uid") { type = NavType.LongType; defaultValue = -1L },
    navArgument("mailto") { type = NavType.StringType; defaultValue = "" },
    navArgument("to") { type = NavType.StringType; defaultValue = "" },
    navArgument("held") { type = NavType.StringType; defaultValue = "" },
    navArgument("fromList") { type = NavType.BoolType; defaultValue = false },
)

/** Opens the composer from the mail list, over a mail of it: to answer or forward the mail, or to go on with a draft. */
internal fun NavController.composeFromMailList(mode: ComposeMode, folder: String, uid: Long) =
    navigate(MailRoutes.compose(mode, folder, uid, fromList = true))
