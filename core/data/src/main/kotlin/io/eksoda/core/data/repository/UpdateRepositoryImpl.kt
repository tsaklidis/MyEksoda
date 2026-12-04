package io.eksoda.core.data.repository

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import io.eksoda.core.data.di.IoDispatcher
import io.eksoda.core.model.AppUpdate
import io.eksoda.engine.update.ReleaseCheck
import io.eksoda.engine.update.ReleaseCheckFailure
import io.eksoda.engine.update.ReleaseChecker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UpdateRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val checker: ReleaseChecker,
    @IoDispatcher private val io: CoroutineDispatcher,
) : UpdateRepository {
    /** The installed versionName, read once; empty when unreadable (the check then fails). */
    private val installedVersion: String by lazy {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        } catch (_: PackageManager.NameNotFoundException) {
            ""
        }
    }

    /**
     * Whether the release APK updates this build. A debuggable build has another application id
     * (`.debug`) and signature: the APK would install beside it as a second app with no data.
     */
    private val releaseBuild: Boolean
        get() = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    override suspend fun check(): Result<AppUpdate?> {
        val version = withContext(io) { installedVersion }
        return when (val result = checker.check(version, offerApk = releaseBuild)) {
            ReleaseCheck.UpToDate -> Result.success(null)

            is ReleaseCheck.Available ->
                Result.success(AppUpdate(result.version, result.url, result.isApk))

            is ReleaseCheck.Failed ->
                Result.failure(UpdateCheckException(result.reason.toError()))
        }
    }

    private fun ReleaseCheckFailure.toError(): UpdateCheckError = when (this) {
        ReleaseCheckFailure.OFFLINE -> UpdateCheckError.OFFLINE
        ReleaseCheckFailure.BUSY -> UpdateCheckError.BUSY
        ReleaseCheckFailure.UNREADABLE -> UpdateCheckError.UNREADABLE
    }
}
