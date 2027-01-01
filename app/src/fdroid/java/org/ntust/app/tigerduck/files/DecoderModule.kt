package org.ntust.app.tigerduck.files

import javax.inject.Inject
import javax.inject.Singleton

/** F-Droid's build has libVLC inside and no store to ask; the play flavor's class of this name has both sides. */
@Singleton
class DecoderModule @Inject constructor() : DecoderInstaller by DecoderInstaller.None {
    companion object {
        const val FROM_STORE = false
    }
}
