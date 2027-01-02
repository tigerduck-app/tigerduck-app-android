# Account state

What the phone app keeps on the device, by account, and what clears it when that account signs
out. The school account, School Mail and the library account each sign in and out on their own
(decided for Android on 2026-10-22), so a school sign-out leaves the other two. Every sign-out is
`SignOutPlans.signOut(reason)`. The school's plan clears at once in `clearAccount`, with the
stores `SchoolStores.atOnce` lists, then leaves `SchoolStores.late` and the widgets to the wipe in
`SignOutWipe`; `AccountSessionEffects.onSignedOut` follows every school sign-out wherever it came
from. A sign-out a process death cut short is finished at the next start by
`SignOutPlans.finishOwedSignOut()`, which runs the same `clearAccount`, so what a sign-out clears
has one list. A typed sign-in as another student runs that sign-out once the school accepts, and
stores nothing until its wipe is done. School Mail's sign-out is `MailAccount.signOut()`, and the
library's is `LibrarySession.signOut()`, each run only by `SignOutPlans`.

The school account's edits that have yet to reach the backend wait in the outbox (`Outbox`), one
channel per queue, each in its queue's own file or keys: their rows below say what clears them. The
outbox is one of `SchoolStores.late`, so the school's sign-out also clears what its channels hold in
memory, before DataCache's clearing takes the queue files.

`AccountStateInventoryTest` reads the tables of stored state below and fails in these cases:

- a store the app declares has no row: a SharedPreferences or DataStore file it opens, a key of
  such a file, a file or folder DataCache keeps, or a database it names;
- the sources open a store under a name the check cannot work out, or read or write a key it
  cannot read;
- a row names a store that is no longer declared;
- a file that outlives the accounts is listed as a whole: its keys are listed instead (scope
  `keys`), so a key of an account added to it later gets a row of its own;
- a row of an account names nothing that clears it, or the function it names no longer clears
  it:
  - a key is cleared by a `remove` of it, by setting it to an empty value, or by the `clear()` of
    its `AccountKey`, named directly, through a constant that holds it, or through a function or
    property declared with it;
  - a DataCache file is cleared by a statement that names it and deletes;
  - a file an account owns whole is cleared by a function of a source that opens it, which
    clears the file or removes each of its keys;
  - with `via`, the function must make that call instead;
- a school row's clearer is reached by nothing the school's sign-out runs: its own steps, each
  store on a list of `SchoolStores` (at its `forgetAccount`) and what follows every school sign-out
  (`AccountSessionEffects.onSignedOut`), each call followed to the type it is made on. A key of a
  build before, which its store takes up as it opens and nothing writes again, counts as cleared;
- a store of an account's data, a type that is `AccountScoped` or `LateAccountScoped`, is on no
  list of `SchoolStores`. A store is cleared by name, from a list, so one this process never built
  is cleared too.

The check reads a key passed through a parameter at its constant: a source of one file names
those `KEY_…`, `K_…` or `…_KEY`.

`AccountSwitchTest` starts with the first student's data on the device:

- every key the rows give the school account, typed as its source reads it;
- every file the rows give to DataCache, in the folder DataCache keeps it in;
- a bulletin snapshot and an imported class table, each with a write cut short beside it, and
  the in-app browser's data.

It then signs that student out with the real school plan of `SignOutPlans` and `AccountSessionEffects`.
It signs a second student in through `AuthService.login()`, against hand-made school pages, and
checks that nothing of the first is left. The first student's School Mail and library account
stay.

Scopes:

- `school`: the school account. Cleared at its sign-out.
- `mail`: School Mail. Cleared at its sign-out.
- `library`: the library account. Cleared at its sign-out.
- `owed`: the device unregister a school sign-out still owes. It outlasts the sign-out until the
  server has it (`DepartingDeviceUnregister`), and is cleared then.
- `device`: outlives every account: settings, the device's own identity and state, public school
  data and the debug tools.
- `keys`: a file listed by its keys, each with a row of its own.

## Stores the check cannot read

| Store | Cleared by |
|---|---|
| The sign-out a process death may cut short: `tigerduck_account_wipe` `owed`, set before anything is cleared, with a hash of the student who left in `who`, and taken off when the session opens after the last wipe, a full reset's own wipe among them. While it is set the school session stays closed. A start that finds it finishes the sign-out (`clearAccount`, `AccountSessionEffects.onSignedOut` and the wipe) when that student is still stored or nobody is, and drops the marker, clearing nothing, for anyone else. A clearing with a step that failed still wipes, but leaves the marker on and the session closed for the next start to try again; `tries` counts those, and the third failure ends the sign-out as far as it got and opens the session | `SignOutWipe` |
| The school session's cookies, in memory | `NtustSessionManager.signOut()` in `SignOutPlans`' school `clearAccount`. The phone's own cookie at SSO stays (`sso_device_cookie` below) |
| Answers shared between callers, in memory: the course list, Moodle's enrollments and assignments, the empty-classroom days. No `SignInBound`: the first two are fetches a sign-out must also stop, and a day is a map a read adds to, which keeps only under its sign-in | `CourseService.cancelSharedFetches()`, `MoodleService.cancelSharedFetches()` and `forgetEmptyClassroom` in `SignOutPlans`' school `clearAccount` |
| Bulletin snapshots, `filesDir/bulletins/`, and what a write a process death cut short left there | `BulletinCache.clear()`, which `SignOutPlans`' school `clearAccount` starts after the demo's exit |
| The information system's portal links, `filesDir/portal/`, and what a write a process death cut short left there | `PortalLinksCache.clearIn()`, which `SignOutPlans`' school `clearAccount` starts after the demo's exit; every read and write waits for the clear, and one a process death cut short is redone at the next start |
| Imported class tables, `noBackupFilesDir/imported_class_tables.json`, and the `.tmp` a write a process death cut short left beside it. The pen pals are kept there too, each with its record (`penPal`: the school's name, when they paired, both sides' switches (this term's and the past terms' class tables, the clubs and the assignments), whether and by whom it is paused, the versions listed and applied, the clubs and the course colors read), and so is the ETag of the pen pal list they were read from (`penPalsETag`) | `ImportedClassTableStore.clearForSignOut()`, first of `SchoolStores.late`, in the wipe the school's sign-out starts, which takes the pen pals and the ETag with the rest, so the next account's first list read asks in full; another student's sign-in empties it too (`accountDidSignIn`) |
| The student's own code on screen (`PenPalCodeViewModel`), their class table's share on screen (`ShownClassTableShare`) and a pairing request under way (`ClassTableImportViewModel.pairing`), each held at the activity, in memory | Ended at the school's sign-out (`AccountSession.changes`). Its sign-in has ended by then, so the request's withdrawal is not sent, as on iOS: the backend ends a one-time code's request nobody reads in 10 s. The code is the student's link, which stays theirs until they reset it, so there is nothing to take back |
| What the pen pal reads hold in memory alone (`PenPalRefresh`): each pen pal's assignments, which carry another student's descriptions and are read again after a launch and which terms of their class tables the course lookups took on (`PenPalCourseLookups`) | `PenPalRefresh.forgetAccount()`, one of `SchoolStores.atOnce`, which forgets the lookups too; an answer that arrives after its sign-in ended is not kept |
| Which courses take Moodle's default color, `noBackupFilesDir/moodle_course_colors.json`, and the `.tmp` a write a process death cut short left beside it | `MoodleColorStore.forgetAccount()` in `AccountSessionEffects.onSignedOut`; a sign-out a process death cut short is caught at the next load, which deletes a file whose owner (a hash of the student ID kept in it) is not the student signed in, or any file while signed out (`MoodleColorStore.ensureLoaded()`) |
| What the outbox and the pull hold in memory for the account: a parked edit's one more try in this process, and the attempts counted for this process where a queue keeps none on disk; the courses the last course upload left out as tombstoned, for the course overrides' parked changes (`CourseOverrideMemory`); each field's last acknowledged write, by the backend's clock, which a pull keeps this phone's value of over an older snapshot (`AckClock`, LWW D12); and whether this process has pulled for the sign-in (`FirstPullGate`). The edits themselves are in each queue's own file or keys, which their rows clear | `Outbox.forgetAccount()`, on `SchoolStores.late` before DataCache, whose clearing takes the queue files. The skipped courses, the acknowledgments and the gate are each in a `SignInBound`, which reads empty once its sign-in has ended |
| The notification permission last sent to the backend for a sign-in, in memory | Nothing: `NotificationPermissionReport` keeps it with the sign-in it went under, and reports again under any other |
| A share link held for a sign-in, in memory | Nothing: `HeldShareLink` keeps it in a `SignInBound`, which reads empty once its sign-in has ended. So does `HomeSyncState.lastKnownRevision`, the watermark of the backend's change feed, and `PenPalPictures`, which pen pals' pictures a viewer was given; the files go with the downloaded Moodle files. The pictures a list of pen pals, requests or blocked students draws (`PenPalListPicturesViewModel`) are kept in memory for one sign-in, and are gone with its page or at the school's sign-out (`AccountSession.changes`) |
| An upload a school or Moodle fetch derived, waiting in memory for this process's first pull | Nothing: `SchoolUploads` waits on `FirstPullGate`, which lets go of it at the sign-out's event, its sign-in ended, and the upload is dropped. The upload ledger never recorded it, so the next sign-in's fetch sends its own |
| The demo account | `DemoAccount.exit()` in `SignOutPlans`' school `clearAccount`, after everything that must still see the demo |
| The demo account's course changes, written in `course_changes` where the account's are kept, and its club directory and activities, shown in `ClubDirectory` and `ClubActivities` in memory alone | `DemoAccount.exit()`, before it lowers the demo flag, so a sign-out a process death cut short runs it again at the next start: it empties the course changes and shows the stored directory again. The demo's club subscriptions, its activities and its transcript (`score_<id>.json`) go with the account's own stores |
| The in-app browser's WebView data, cookies, downloads, the list of the files it saved (`noBackupFilesDir/browser_downloads.json`) and photo uploads (`cacheDir/browser_uploads/`) | `BrowserDataCleaner.clear()`, which `AccountSessionEffects` runs after each sign-out and sign-in; `BrowserCleanup` keeps it owed across a process death |
| The WebView profiles a page opened at the student's risk loads in, one for each browser opened so, which start signed in to nothing but where the student may sign in by hand (`BrowserRiskProfiles`) | What each keeps: as its browser closes, and in `BrowserDataCleaner.clear()` (`AndroidWebViewStorage`) after each sign-out and sign-in. The profile itself, which the process that loaded it cannot delete, in a later process before anything loads it: at the start, as a browser opens, and in that clearing (`BrowserRiskProfiles.sweep`). `tigerduck_browser_cleanup` `risk_profiles` keeps each one's name, written before its profile can be made, until it is deleted |
| The WebView profile the links the app was handed load in (`BrowserLinksProfile`, `tigerduck-links`), one for all of them, which the app signs in to nothing but where the student may sign in by hand | Everything it keeps, in `BrowserDataCleaner.clear()` (`AndroidWebViewStorage`) after each sign-out and sign-in, and by Settings' website data (`BrowserDataCleaner.clearWebsiteData()`); a clearing that does not report keeps the browser's clearing owed (`BrowserCleanup`). The profile itself stays, under its one name |
| Delivered notifications of the school account | `AccountNotifications.cancelAll()` in `AccountSessionEffects.onSignedOut` |
| Assignment reminders' alarms | `AssignmentNotificationScheduler.cancelAllTracked()` in `AccountSessionEffects.onSignedOut` |
| The Live Update and its alarms | `LiveActivityManager.stop()` in `AccountSessionEffects.onSignedOut` |
| Background sync work, WorkManager's `homework_refresh_periodic` and `sync_trigger` | `BackgroundSyncWorker.cancel()` in `AccountSessionEffects.onSignedOut` |
| The backend's device registration | `PushRegistrationService.unregister()` in `SignOutPlans`' school `clearAccount`, sent with the departing session until it lands: WorkManager's `departing_device_unregister` and the `owed` rows below |
| Crash reports not sent yet, on the Play build alone (`CrashReports`): `noBackupFilesDir/crash_reports/`, the reports waiting (`pending.json`, with its size in `pending.count`), each crash the uncaught handler wrote for the next launch (`uncaught-*.json`), and the `.tmp` a write a process death cut short left. Each report names the internal user id of the launch that crashed | `CrashReports.forgetAccount()`, one of `SchoolStores.atOnce`, so a sign-out a process death cut short clears them again at the next start (`finishOwedSignOut`), before the crash reports start. A report the start takes up afterwards that names an account no longer signed in, from a past launch's exit info, is dropped. The F-Droid build keeps none |
| The internal user id a crash of this process names, on the Play build alone: in memory (`CrashAccount`) and kept with the process for its exit info (`ActivityManager.setProcessStateSummary`, beside the build and Android release), from the backend's access token | `V3TokenStore.clear()`, which the school's sign-out runs, tells `CrashAccount` there is none, which drops both; the exit info of a process that ended before keeps its own, which only a report of that exit reads |
| Widgets, and the imported class table a Today or Week widget was set to show (`WidgetClassTable.PersonKey`, the person's id in the widget's Glance state) | `WidgetUpdater.updateAll()`, the last step of the wipe the school's sign-out starts, after the imported class tables are cleared, so a widget set to someone draws the user's own again. The id stays, naming no one, until the widget is removed, when Glance deletes its state |
| The watch's schedule | `WearScheduleBridge.publish()`, which `TigerDuckApp` runs at each sign-in and sign-out and which sends no courses while no one is signed in; the library account on the watch follows the library's own sign-out |
| School Mail's cache (`cacheDir/mail/`), the mail held to send (`noBackupFilesDir/mail_held_sends/`), its checks (WorkManager) and its notifications | `MailAccount.signOut()` |
| The library's pass code, in memory | `LibrarySession.refresh()`, which `LibrarySession.signOut()` calls |
| Entries taken out of an opened archive, `cacheDir/archive_entries/` | deleted when the viewer closes; a folder a process death left goes once it is a day old, when the next archive opens; not at a sign-out |
| Exported class table images, `cacheDir/class_table_export/` | kept a day so a share target can still read one, then swept by the next export; not at a sign-out |
| The PDF of a document scanned for a mail, which Google's scanner leaves in `cacheDir/mlkit_docscan_ui_client/`, on the Play build alone | moved into School Mail's cache as the scanner closes (`MailCache.takeScanIf`), or deleted when its mail no longer takes it. What no composer waits for goes as a composer opens or closes, as the scanner's page closes, and at School Mail's sign-out with its cache (`MailCache.sweepScans`) |
| The TLS pin document, `noBackupFilesDir/tls/` | device |
| The debug viewer samples, `cacheDir/viewer_samples/` | device |
| The course catalog of each term in each language, the school's for every student, with its ETag, `cacheDir/course_catalog/`, which Add course searches (`CourseCatalogFiles`) | device |

## SharedPreferences and DataStore files

| Store | Name | Scope | Cleared in |
|---|---|---|---|
| prefs | `academic_calendar` | keys | |
| prefs | `app_home` | keys | |
| prefs | `bulletin_read_state` | school | `BulletinReadStateStore.kt` `clear` |
| prefs | `inbox` | school | `InboxStore.kt` `forgetAccount` |
| prefs | `inbox_settings` | keys | |
| prefs | `empty_classroom` | keys | |
| prefs | `home_settings` | keys | |
| prefs | `cjk_centering` | keys | |
| prefs | `club_activities` | school | `ClubActivities.kt` `clear` |
| prefs | `club_directory` | keys | |
| prefs | `club_subscriptions` | school | `ClubSubscriptions.kt` `clear` |
| prefs | `course_changes` | school | `CourseChangeStore.kt` `clearFile` |
| prefs | `course_evaluation_reports` | keys | |
| prefs | `course_evaluation_rules` | keys | |
| prefs | `course_evaluations` | school | `EvaluationMemory.kt` `clear` |
| prefs | `crash_reports` | keys | |
| prefs | `class_preparing_tracker` | keys | |
| prefs | `debug_clock` | keys | |
| prefs | `debug_fixture` | keys | |
| prefs | `debug_home_snow` | keys | |
| prefs | `debug_moodle` | keys | |
| prefs | `debug_outside_apps` | keys | |
| prefs | `decoder_module` | keys | |
| prefs | `moodle_files` | keys | |
| prefs | `notification_tracker` | school | `AssignmentNotificationScheduler.kt` `cancelAllTracked` |
| prefs | `pen_pal_link` | school | `PenPalLinkStore.kt` `forgetAccount` |
| prefs | `pen_pal_requests` | school | `PenPalRequestStore.kt` `forgetAccount` |
| prefs | `pen_pals` | school | `PenPalPreferences.kt` `clear` |
| prefs | `pen_pals_page` | school | `PenPalsPageOrder.kt` `forgetAccount` |
| prefs | `push_diagnostics` | keys | |
| prefs | `school_mail_dev_server` | keys | |
| prefs | `school_mail_state` | mail | `MailStateStore.kt` `clear` |
| prefs | `server_push` | keys | |
| prefs | `server_push_intent` | keys | |
| prefs | `tigerduck_account_wipe` | keys | |
| prefs | `tigerduck_auth` | keys | |
| prefs | `tigerduck_browser_allowlist` | keys | |
| prefs | `tigerduck_browser_cleanup` | keys | |
| prefs | `tigerduck_browser_settings` | keys | |
| prefs | `tigerduck_credentials` | keys | |
| prefs | `tigerduck_live_activity` | keys | |
| prefs | `tigerduck_outbox` | keys | |
| prefs | `tigerduck_permissions` | keys | |
| prefs | `tigerduck_prefs` | keys | |
| prefs | `tigerduck_sync` | school | `AppPreferences.kt` `forgetLegacyLastCourseSyncAt` |
| prefs | `tls_pin_acceptances` | keys | |
| prefs | `wear_bridge_state` | keys | |
| prefs | `wear_watch_seen` | keys | |

A file listed with an account's scope is cleared whole, and its keys have no rows.

The club subscriptions (`club_subscriptions`: the `club_subscriptions` settings document as this
phone holds it, and whether a change of it has yet to reach the backend) and the club activity
feed fetched for them (`club_activities`, with its ETag) are the school account's, and its sign-out
drops both, as one of `SchoolStores.atOnce`. The activities the student ignores are in that document
(`ignored`), each with its Taipei day; one leaves it a day after its own. A build before 4.3 kept
them on that phone alone, under `club_activities`' `ignoredClubActivities`: `ClubSubscriptions` takes
them into the document once, stamped 1970, and removes the key. The club directory (`club_directory`,
with when it was fetched and its `max-age`) is the school's public list of clubs, the same for every
student, so it is the device's, as on iOS.

The display choices are the class table's switches, Home's sections and the bottom bar's tabs
(`DisplayChoices`). What the phone shows stays under the keys it always had (`alwaysShowPeriodsABC`,
`showClassroomInClassTable`, `pinTodayCoursesOnClassTable`, `outlineRequiredCourses`,
`showWithdrawnCourses`, `homeSections`, `configuredTabs`), and the same file holds the
`schedule_display` and `home_layout` settings documents as this phone has them, whether a change of
either has yet to reach the backend, and whose they are: a hash of the student ID, the demo, or
nobody. Each change is one write with its owner. No sign-out clears them, as on iOS: the same student
finds them again, a change not sent yet included. Every typed sign-in, before it shows, every start,
and every edit and sync check the owner against the account stored (`DisplayChoices.claim`), and
anyone else's go, the demo's included, so that no student sees or sends another's. Signed out, they
are sent for nobody, and a sync asks again before each request whose they are, as one begun signed out
would go on under whoever signs in (`StampedDocumentStore.sendsFor`). A full reset clears
them. What a phone showed at its update, or was given since, with nobody signed in belongs to nobody,
as whose it was is not known: the next student to sign in has it as it is, and sends it only once they
change it. The course name size is the phone's alone.

The pen pals' document (`pen_pals`: the `pen_pals` settings document as this phone holds it, with
each pen pal's nickname and list section, their order and the student's own nickname, and whether a
change of it has yet to reach the backend) is the school account's, and its sign-out drops it, as
one of `SchoolStores.atOnce`. The demo account's edits are kept there but never marked unsent.

The pen pals page has an order of its own, a second document of the same kind (`pen_pals_page`).
Beside it the phone keeps the number of requests that wait for an answer (`pen_pal_requests`), so
the dot shows at the next start before the list is read, and the student's own pairing link with
their name (`pen_pal_link`), so the code shows with no connection. All three are the school
account's and `SchoolStores.atOnce` drops them at its sign-out. What a request says is held in
memory alone, as are the students the demo account blocked (`DemoPenPalBlocks`, in a `SignInBound`).

## Keys of `tigerduck_prefs`

`AppPreferences`, with the school account's keys in `SchoolKeys`, which write only with a `SignIn`,
the display sizes `DisplayScale` names and the device ID `PushIdentity` keeps through
`getOrCreateString`.

`minimumVersion` is the oldest version the official backend last said it serves, for this build's
channel, and `minimumVersionFrom` that backend (`RequiredUpdate`): kept so a version below it is
blocked from the first frame of the next start, and judged against the version that runs each time,
so an update starts free. No student's, so no sign-out clears them; a full reset does.

| Store | Name | Scope | Cleared in |
|---|---|---|---|
| tigerduck_prefs | `accentColorHex` | device | |
| tigerduck_prefs | `accentGradient` | device | |
| tigerduck_prefs | `accentGradientDirection` | device | |
| tigerduck_prefs | `accentGradientEndHex` | device | |
| tigerduck_prefs | `accentGradientOnLiveActivities` | device | |
| tigerduck_prefs | `accentGradientOnWatch` | device | |
| tigerduck_prefs | `accentGradientOnWidgets` | device | |
| tigerduck_prefs | `accentGradientStartHex` | device | |
| tigerduck_prefs | `alwaysShowPeriodsABC` | device | |
| tigerduck_prefs | `analyticsEnabled` | device | |
| tigerduck_prefs | `announcementApiBaseUrlOverride` | device | |
| tigerduck_prefs | `appIcon` | device | |
| tigerduck_prefs | `appIconOrder` | device | |
| tigerduck_prefs | `appLanguage` | device | |
| tigerduck_prefs | `appTextScale` | device | |
| tigerduck_prefs | `appUiScale` | device | |
| tigerduck_prefs | `assignmentMarksSyncedOnce` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `assignmentsUploadFingerprint` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `assignmentsUploadedAtMs` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `backgroundCoursesSyncedAtMs` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `backgroundCoursesTerm` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `backgroundOverridesSyncedAtMs` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `browserPreference` | device | |
| tigerduck_prefs | `classReminderEnabled` | device | |
| tigerduck_prefs | `classReminderLeadMinutes` | device | |
| tigerduck_prefs | `classReminderSettingsMigrated` | device | |
| tigerduck_prefs | `classRemindersRemoved` | device | |
| tigerduck_prefs | `classTableSelectedSemester` | school | `AppPreferences.kt` `forgetSchoolChoices` |
| tigerduck_prefs | `classroomMandarinDisplay` | device | |
| tigerduck_prefs | `cloudSyncEnabled` | device | |
| tigerduck_prefs | `configuredTabs` | device | |
| tigerduck_prefs | `courseNameScale` | device | |
| tigerduck_prefs | `coursesUploadFingerprint:*` | school | `AppPreferences.kt` `removeCourseUploads` |
| tigerduck_prefs | `coursesUploadRoster:*` | school | `AppPreferences.kt` `removeCourseUploads` |
| tigerduck_prefs | `coursesUploadedAtMs:*` | school | `AppPreferences.kt` `removeCourseUploads` |
| tigerduck_prefs | `dataSchemaVersion` | device | |
| tigerduck_prefs | `departmentUploadFingerprint` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `disableScreenCaptureProtection` | device | |
| tigerduck_prefs | `displayChoicesFeatures` | device | |
| tigerduck_prefs | `displayChoicesOwner` | device | |
| tigerduck_prefs | `emptyClassroomBuilding` | school | `EmptyClassroomSignOut.kt` `forgetEmptyClassroom` |
| tigerduck_prefs | `firstTriggerPromptSeen.*` | device | |
| tigerduck_prefs | `flipToLibraryDefaultOffChecked` | device | |
| tigerduck_prefs | `flipToLibraryEnabled` | device | |
| tigerduck_prefs | `fullResetOwed` | device | |
| tigerduck_prefs | `guessDepartmentsInCourseMembers` | device |  |
| tigerduck_prefs | `haptic_duration_*` | device | |
| tigerduck_prefs | `haptic_strength_*` | device | |
| tigerduck_prefs | `hasCompletedOnboarding` | device | |
| tigerduck_prefs | `hasPickedClassReminderLead` | device | |
| tigerduck_prefs | `hasUnconfirmedAssignmentSyncEdit` | school | `NotificationSettingsSync.kt` `cancelPendingPushes` via `assignmentStore.hasUnconfirmedEdit = false` |
| tigerduck_prefs | `hasUnconfirmedClassReminderSyncEdit` | school | `AppPreferences.kt` `forgetClassReminders` |
| tigerduck_prefs | `holidayNotifyOverrides` | school | `AppPreferences.kt` `forgetHolidayOverrides` |
| tigerduck_prefs | `holidayOverrideEditTimes` | school | `AppPreferences.kt` `forgetHolidayOverrides` |
| tigerduck_prefs | `holidayOverridesAwaitingUpload` | school | `AppPreferences.kt` `forgetHolidayOverrides` |
| tigerduck_prefs | `homeAssignmentFilter` | device | |
| tigerduck_prefs | `homeLayoutDocument` | device | |
| tigerduck_prefs | `homeLayoutUnsent` | device | |
| tigerduck_prefs | `homeSections` | device | |
| tigerduck_prefs | `invertSliderDirection` | device | |
| tigerduck_prefs | `lastSeenCoursesResetAt` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `lastSeenWhatsNewVersionCode` | device | |
| tigerduck_prefs | `manualGrades` | school | `AppPreferences.kt` `forgetSchoolChoices` |
| tigerduck_prefs | `lastSyncedAssignmentReminderSettings` | school | `NotificationSettingsSync.kt` `cancelPendingPushes` via `lastSynced.assignments = null` |
| tigerduck_prefs | `lastSyncedClassReminderSettings` | school | `AppPreferences.kt` `forgetClassReminders` |
| tigerduck_prefs | `lastSyncedLiveActivitySettings` | school | `NotificationSettingsSync.kt` `cancelPendingPushes` via `lastSynced.liveActivity = null` |
| tigerduck_prefs | `lastSyncedSettingsSeedDone` | device | |
| tigerduck_prefs | `lastUpdatePromptEpoch` | device | |
| tigerduck_prefs | `lastUpdatePromptVersionCode` | device | |
| tigerduck_prefs | `legacyNotificationChannelsDeleted` | device | |
| tigerduck_prefs | `libraryFeatureEnabled` | device | |
| tigerduck_prefs | `librarySyncedAtMs` | library | `AppPreferences.kt` `forgetLibrarySynced` |
| tigerduck_prefs | `libraryTabKeepChecked` | device | |
| tigerduck_prefs | `mailBarQuestionAsked` | device | |
| tigerduck_prefs | `mailTextZoom` | device | |
| tigerduck_prefs | `marksNowOnClassTable` | device | |
| tigerduck_prefs | `minimumVersion` | device | |
| tigerduck_prefs | `minimumVersionFrom` | device | |
| tigerduck_prefs | `moodleOpenIn` | device | |
| tigerduck_prefs | `notifyAssignmentOffsets` | device | |
| tigerduck_prefs | `notifyAssignments` | device | |
| tigerduck_prefs | `onboardingVersion` | device | |
| tigerduck_prefs | `outlineRequiredCourses` | device | |
| tigerduck_prefs | `pendingConflictCategories` | school | `AppPreferences.kt` `forgetSchoolChoices` |
| tigerduck_prefs | `perAppLocaleAdopted` | device | |
| tigerduck_prefs | `pinMyselfInCourseMembers` | device | |
| tigerduck_prefs | `pinTodayCoursesOnClassTable` | device | |
| tigerduck_prefs | `plainTextFileDarkTheme` | device | |
| tigerduck_prefs | `plainTextFileFontSize` | device | |
| tigerduck_prefs | `plainTextFileShowsLineNumbers` | device | |
| tigerduck_prefs | `plainTextFileShowsWhitespace` | device | |
| tigerduck_prefs | `plainTextFileWrapsLines` | device | |
| tigerduck_prefs | `previousDefaultTabsChecked` | device | |
| tigerduck_prefs | `privacyPageVersion` | device | |
| tigerduck_prefs | `push.device_uuid` | device | |
| tigerduck_prefs | `rememberAnnouncementFilter` | device | |
| tigerduck_prefs | `reviewPromptAsked` | device | |
| tigerduck_prefs | `reviewPromptDaysUsed` | device | |
| tigerduck_prefs | `reviewPromptLastDay` | device | |
| tigerduck_prefs | `rotationMode` | device | |
| tigerduck_prefs | `savedAnnouncementOrgs` | device | |
| tigerduck_prefs | `scheduleDisplayDocument` | device | |
| tigerduck_prefs | `scheduleDisplayUnsent` | device | |
| tigerduck_prefs | `schoolDataSyncedAtMs` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `schoolDepartment` | school | `AppPreferences.kt` `forgetSchoolChoices` |
| tigerduck_prefs | `schoolDepartmentCheckedAtMs` | school | `AppPreferences.kt` `forgetSchoolChoices` |
| tigerduck_prefs | `schoolDepartmentConfirmed` | school | `AppPreferences.kt` `forgetSchoolChoices` |
| tigerduck_prefs | `semesterCatalogRefreshedAt` | device | |
| tigerduck_prefs | `semesterCatalogSelection` | device | |
| tigerduck_prefs | `semesterCatalogTerms` | device | |
| tigerduck_prefs | `showClassroomInClassTable` | device | |
| tigerduck_prefs | `showWithdrawnCourses` | device | |
| tigerduck_prefs | `skippedUpdateVersionCode` | device | |
| tigerduck_prefs | `ssoLoginTimestamp` | school | `AppPreferences.kt` `clearSsoTimestamp` |
| tigerduck_prefs | `syncAssignmentReminders` | device | |
| tigerduck_prefs | `syncAssignments` | device | |
| tigerduck_prefs | `syncCourseColors` | device | |
| tigerduck_prefs | `syncCourseNames` | device | |
| tigerduck_prefs | `syncCourses` | device | |
| tigerduck_prefs | `syncLiveActivity` | device | |
| tigerduck_prefs | `syncedCategories` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `coursesTakenHlc` | school | `AppPreferences.kt` `clearSyncStamps` |
| tigerduck_prefs | `textFileDarkTheme` | device | |
| tigerduck_prefs | `textFileFontSize` | device | |
| tigerduck_prefs | `textFileShowsLineNumbers` | device | |
| tigerduck_prefs | `textFileShowsWhitespace` | device | |
| tigerduck_prefs | `textFileWrapsLines` | device | |
| tigerduck_prefs | `themeMode` | device | |
| tigerduck_prefs | `useEnglishClassroomAbbreviation` | device | |
| tigerduck_prefs | `useEnglishCourseAbbreviation` | device | |
| tigerduck_prefs | `useWallpaperColors` | device | |
| tigerduck_prefs | `visualPreset` | device | |
| tigerduck_prefs | `widgetTextScale` | device | |
| tigerduck_prefs | `widgetUiScale` | device | |

`rememberAnnouncementFilter`, `savedAnnouncementOrgs` and `libraryFeatureEnabled` are retired:
`AppPreferences` removes the first two when it starts, and `LibraryTabKeepMigration` the third.
The class reminders' keys are retired too (#854): `AppPreferences` removes them when it starts
(`forgetClassReminders`). Two were the school account's, a copy of its document's `courses`
section and an edit of it not yet sent, which nothing writes again. `classRemindersRemoved` records
that `ClassRemindersRemoval` has taken down their alarms, banners and channel, once.
The semester catalog is the school's own list of terms.

## Keys of `tigerduck_credentials`

The encrypted store `CredentialManager` opens, with the backend's tokens (`V3TokenStore`) and the
unregisters still owed, one per backend, by a sign-out or a backend move (`PendingUnregisterPrefs`).
The device secret, which proves the device's id to the backend's anonymous registration, and the
backend's refusal of it (`DeviceSecretPrefs`) are the device's, as `push.device_uuid` is: the full
reset keeps the three.
The school SSO's device cookie, `__Host-sso_device` (`SsoDeviceCookiePrefs`), is the device's too: it
names the phone and no account, and a sign-in without it is one from a new device to the school,
which mails the student a warning (#994). So no sign-out clears it, the school's included, and it is
the one cookie kept across a restart; the full reset removes it.
The `departing_*` keys besides `departing_unregisters` are the single debt an older build kept,
read once and moved into the list.

| Store | Name | Scope | Cleared in |
|---|---|---|---|
| tigerduck_credentials | `departing_access_token` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_base_url` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_device_id` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_expires_at` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_owed_at` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_refresh_token` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_student_id` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_unanswered_refreshes` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `departing_unregisters` | owed | `PendingUnregisterPrefs.kt` `clear` |
| tigerduck_credentials | `library_password` | library | `CredentialManager.kt` `clearLibraryCredentials` |
| tigerduck_credentials | `library_password_refusals` | library | `CredentialManager.kt` `clearLibraryCredentials` |
| tigerduck_credentials | `library_password_refused` | library | `CredentialManager.kt` `takeUpLibraryLatch` |
| tigerduck_credentials | `library_password_refused_at` | library | `CredentialManager.kt` `clearLibraryCredentials` |
| tigerduck_credentials | `library_token` | library | `CredentialManager.kt` `clearLibraryCredentials` |
| tigerduck_credentials | `library_token_expiry` | library | `CredentialManager.kt` `clearLibraryCredentials` |
| tigerduck_credentials | `library_username` | library | `CredentialManager.kt` `clearLibraryCredentials` |
| tigerduck_credentials | `mail_password` | mail | `CredentialManager.kt` `clearMailCredentials` |
| tigerduck_credentials | `mail_student_id` | mail | `CredentialManager.kt` `clearMailCredentials` |
| tigerduck_credentials | `moodle_private_token` | school | `CredentialManager.kt` `clearNtustCredentials` |
| tigerduck_credentials | `moodle_token` | school | `CredentialManager.kt` `clearNtustCredentials` |
| tigerduck_credentials | `ntust_password` | school | `CredentialManager.kt` `clearNtustCredentials` |
| tigerduck_credentials | `ntust_student_id` | school | `CredentialManager.kt` `clearNtustCredentials` |
| tigerduck_credentials | `push_device_secret` | device | |
| tigerduck_credentials | `push_device_secret_refused` | device | |
| tigerduck_credentials | `sso_device_cookie` | device | |
| tigerduck_credentials | `v3_access_token` | school | `V3TokenStore.kt` `clear` |
| tigerduck_credentials | `v3_issued_by` | school | `V3TokenStore.kt` `clear` |
| tigerduck_credentials | `v3_refresh_token` | school | `V3TokenStore.kt` `clear` |
| tigerduck_credentials | `v3_refresh_token_sends` | school | `V3TokenStore.kt` `clear` |
| tigerduck_credentials | `v3_student_id` | school | `V3TokenStore.kt` `clear` |
| tigerduck_credentials | `v3_token_expires_at` | school | `V3TokenStore.kt` `clear` |

`library_password_refused` is the refusal flag of builds before the count; the store takes it up
into `library_password_refusals` when it opens.

## Keys of the other files

| Store | Name | Scope | Cleared in |
|---|---|---|---|
| academic_calendar | `etag` | device | |
| academic_calendar | `payload` | device | |
| app_home | `endpoint` | device | |
| app_home | `etag` | device | |
| app_home | `fetchedAt` | device | |
| app_home | `payload` | device | |
| cjk_centering | `corrections` | device | |
| cjk_centering | `key` | device | |
| club_directory | `max_age` | device | |
| club_directory | `payload` | device | |
| club_directory | `stored_at` | device | |
| course_evaluation_reports | `reported_pages` | device | |
| course_evaluation_rules | `endpoint` | device | |
| course_evaluation_rules | `etag` | device | |
| course_evaluation_rules | `payload` | device | |
| crash_reports | `exit_info_seen` | device | |
| class_preparing_tracker | `slot_request_codes` | device | |
| debug_clock | `frozen` | device | |
| debug_clock | `instant_millis` | device | |
| debug_clock | `saved_at_real_millis` | device | |
| debug_fixture | `demo_mode` | device | |
| debug_fixture | `demo_moodle_read` | device | |
| debug_fixture | `library_qr_content` | device | |
| debug_fixture | `library_qr_fake_signed_in` | device | |
| debug_fixture | `library_username` | device | |
| debug_fixture | `student_id` | device | |
| debug_home_snow | `on` | device | |
| debug_moodle | `private_token` | device | |
| debug_moodle | `site` | device | |
| debug_moodle | `token` | device | |
| debug_outside_apps | `missing` | device | |
| decoder_module | `awaited` | device | |
| inbox_settings | `tellsNews` | device | |
| empty_classroom | `buildingOrder` | device | |
| home_settings | `showsAssignmentScores` | device | |
| moodle_files | `folder_salt` | device | |
| push_diagnostics | `bulletin_push_enabled` | device | |
| push_diagnostics | `has_token` | device | |
| push_diagnostics | `last_error` | device | |
| push_diagnostics | `pen_pal_push_enabled` | device | |
| push_diagnostics | `registered` | device | |
| push_diagnostics | `registered_at` | device | |
| push_diagnostics | `registered_content` | device | |
| push_diagnostics | `reported_build` | device | |
| push_diagnostics | `server_push_user_opt_out` | device | |
| push_diagnostics | `sync_preferences_owed` | device | |
| school_mail_dev_server | `domain` | device | |
| school_mail_dev_server | `enabled` | device | |
| school_mail_dev_server | `imap_host` | device | |
| school_mail_dev_server | `imap_port` | device | |
| school_mail_dev_server | `imap_security` | device | |
| school_mail_dev_server | `smtp_host` | device | |
| school_mail_dev_server | `smtp_port` | device | |
| school_mail_dev_server | `smtp_security` | device | |
| server_push | `seen_ids_json` | device | |
| server_push | `seen_ids` | device | |
| server_push_intent | `token` | device | |
| tigerduck_account_wipe | `owed` | device | |
| tigerduck_account_wipe | `tries` | device | |
| tigerduck_account_wipe | `who` | device | |
| tigerduck_auth | `stored_password_refusals` | school | `StoredPasswordLatch.kt` `forget` |
| tigerduck_auth | `stored_password_refused_at` | school | `StoredPasswordLatch.kt` `forget` |
| tigerduck_auth | `stored_password_rejected_reason` | school | `StoredPasswordLatch.kt` `forget` |
| tigerduck_auth | `stored_password_rejected` | school | `StoredPasswordLatch.kt` `takeUpLatch` |
| tigerduck_auth | `stored_password_wrong` | school | `StoredPasswordLatch.kt` `forget` |
| tigerduck_auth | `stored_password_last_answered` | school | `StoredPasswordLatch.kt` `forget` |
| tigerduck_auth | `stored_password_asked_wait_ms` | school | `StoredPasswordLatch.kt` `forget` |
| tigerduck_browser_allowlist | `allow_every_site` | device | |
| tigerduck_browser_allowlist | `custom_entries` | device | |
| tigerduck_browser_cleanup | `pending` | device | |
| tigerduck_browser_cleanup | `request` | device | |
| tigerduck_browser_cleanup | `risk_profiles` | device | |
| tigerduck_browser_settings | `appearance` | device | |
| tigerduck_browser_settings | `desktop/*` | school | `BrowserSettings.kt` `clearSites` |
| tigerduck_browser_settings | `zoom/*` | school | `BrowserSettings.kt` `clearSites` |
| tigerduck_live_activity | `assignment_lead_sec` | device | |
| tigerduck_live_activity | `class_lead_sec` | device | |
| tigerduck_live_activity | `dismissed` | school | `LiveActivityManager.kt` `stop` via `preferences.forgetDismissed()` |
| tigerduck_live_activity | `dismissed_under` | school | `LiveActivityManager.kt` `stop` via `preferences.forgetDismissed()` |
| tigerduck_live_activity | `enabled` | device | |
| tigerduck_live_activity | `has_unconfirmed_sync_edit` | school | `NotificationSettingsSync.kt` `cancelPendingPushes` |
| tigerduck_live_activity | `show_assignment` | device | |
| tigerduck_live_activity | `show_class_preparing` | device | |
| tigerduck_live_activity | `show_in_class` | device | |
| tigerduck_live_activity | `show_on_lock_screen` | device | |
| tigerduck_live_activity | `sound_assignment` | device | |
| tigerduck_live_activity | `sound_class_preparing` | device | |
| tigerduck_live_activity | `sound_in_class` | device | |
| tigerduck_outbox | `firstRunMs` | device | |
| tigerduck_permissions | `chip_grant_reread` | device | |
| tigerduck_permissions | `declined_*` | device | |
| tigerduck_permissions | `granted_*` | device | |
| tigerduck_permissions | `muted_*` | device | |
| tls_pin_acceptances | `acceptances` | device | |
| wear_bridge_state | `libraryCredentialEpoch` | device | |
| wear_bridge_state | `tlsPinsEpoch` | device | |
| wear_watch_seen | `watch_seen` | device | |

`moodle_files` holds the salt that names the downloaded files' folders, which the sign-out
deletes with DataCache's. `class_preparing_tracker` is where class reminders kept their alarms'
request codes: `ClassRemindersRemoval` reads them once, to cancel the alarms an older build left,
and deletes the file (#854). `stored_password_rejected` is the refusal flag of builds before the
count; the latch takes it up into `stored_password_refusals` when it opens.
`stored_password_wrong` says whether the school called the password wrong in the run of failures
counted, which alone shows the banner, and `stored_password_last_answered` whether the last one
got an answer, as a lost one waits no more than 5 minutes (#928), unless a 429's Retry-After,
kept in `stored_password_asked_wait_ms`, asked for longer. A count from a build before
them is called wrong only when its `stored_password_rejected_reason` is the school's line. A site's
zoom and desktop choice go with the in-app browser's clearing (`BrowserDataCleaner.clear()`),
which `AccountSessionEffects` runs after each sign-out and sign-in.

`push_diagnostics` also keeps two marks of the device's registration, the device's as the
registration is, which stay at a sign-out. `sync_preferences_owed` says the sync content switches
are owed to the backend (`SyncPreferencePatches`, iOS `syncPreferencesPushPending`): a PATCH of
them whose answer was lost may have been taken or not, so the next full registration of the
device with an account that lands sends them again, in this process or a later one, whoever that
account is. A registration with no account, or one that reports the version alone, leaves them
owed. Schema 9 (4.2.0) sets it once on an install with a switch off, as what one off means changed.

`registered_content` and `registered_at` are the last registration that landed, as a digest, and when
(`RegistrationMark`): one that would say the same within a day is skipped. Both go at a sign-in and a
sign-out; `registered_at` alone when a change of the device's preferences fails.
`reported_build` is the last build a registration of this device carried and the backend
took, a report of the version alone included (`VersionReport`); while it is not this build,
each start tries to report it, which goes only with a backend session. A sign-in carries the
version too but does not count, as it may not have reached the backend.

`crash_reports` keeps, on the Play build alone, the times of the exits `ExitInfos` read last
(`exit_info_seen`), so a native crash or an ANR is reported once. It names no account, and stays
at a sign-out so no exit before it is read again; the reports themselves are in
`noBackupFilesDir/crash_reports/`, which the sign-out clears.

`decoder_module` holds, on the Play build alone, whether a download of the file viewer's decoder was
under way when a process last knew (`awaited`), so the next one hears it out (`DecoderModule.resume`).
It is the device's, and is taken off when Google Play knows of none.

`wear_watch_seen` remembers that a Wear OS watch has been connected to this phone (`WatchSeen`),
which Settings' Gradient on Wear OS waits for. It is the phone's, not an account's, and nothing
forgets it.

`tigerduck_outbox` holds the time this build first ran (`OldEntryTime`), recorded once as the
process starts, before anything writes a queue. An edit an older build queued with no time is
sent with the earliest time it is known to have existed, which that first run bounds (X1). It is
the device's, not an account's: the queues' own files are cleared at a sign-out, and their entries
with them. A full reset leaves it too.

Builds before `age_ms` kept TigerSync's own clock in `tigerduck_sync_clock`. Every write now sends
its age, which the backend stamps itself, and `DataMigration` deletes that file once
(`migrate5to6`).

## DataCache

Under `cacheDir/TigerDuckCache/`, `filesDir/TigerDuckData/` and, for the downloaded Moodle files,
`filesDir/moodle_files/`. A `*` stands for a term or a student ID.

| Store | Name | Scope | Cleared in |
|---|---|---|---|
| cache | `assignments.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `calendar_events.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `closed_assignments.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `course_custom_names.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `course_lookups.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `course_rows_seen.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `courses.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `courses_*.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `deleted_courses.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `hand_added_hides.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `ignored_assignments.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `ignored_courses.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `listed_rooms.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `manual_courses_*.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `marked_completed_assignments.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `moodle/` | school | `DataCache.kt` `clearAllUserData` |
| cache | `moodle_assignments.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `classroom_usage.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `moodle_course_ids.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `moodle_enrolled_course_ids.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `moodle_files/` | school | `DataCache.kt` `clearAllUserData` |
| cache | `moodle_open/` | school | `DataCache.kt` `clearAllUserData` |
| cache | `pending_course_adds.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `pending_course_add_clocks.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `pending_course_add_times.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `pending_course_delete_clocks.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `pending_course_deletes.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `pending_course_ignores.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `pending_course_overrides.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `restored_courses.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `score_*.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `selection_answered_at.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `selection_dropped.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `selection_rosters.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `semester_reset_at.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `server_dropped.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `server_known_courses.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `skipped_dates.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `unsent_marks.json` | school | `DataCache.kt` `clearAllUserData` |
| cache | `*.tmp` | school | `DataCache.kt` `clearAllUserData` |
| cache | `withdrawn_courses.json` | school | `DataCache.kt` `clearAllUserData` |

`marked_completed_assignments.json` held the assignments marked done, which the app no longer offers.
`DataMigration` moves them to `ignored_assignments.json` once and deletes the file (`migrate9to10`); only
the step's failure leaves one, and nothing else reads it.

`*.tmp` is what a write a process death cut short leaves beside the file it was to replace.

## Databases

| Store | Name | Scope | Cleared in |
|---|---|---|---|
| database | `mail_search.db` | mail | `MailAccount.kt` `leaveMailOf` via `searchIndex?.clearUnless` |
| database | `tigerduck.db` | device | |

`tigerduck.db` is the Room database builds before 1.1.6 shipped and nothing used;
`DataMigration` deletes it.
