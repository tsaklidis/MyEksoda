package io.eksoda.core.data.repository

import io.eksoda.core.model.AppUpdate

/**
 * The update check: asks GitHub for the latest release, only when the user taps the version in
 * Settings (core:engine `ReleaseChecker`, through the app's one fetcher).
 */
interface UpdateRepository {
    /**
     * The release newer than the installed app, or null when the app is up to date. Fails with
     * [UpdateCheckException].
     */
    suspend fun check(): Result<AppUpdate?>
}

enum class UpdateCheckError {
    /** GitHub could not be reached: the connection is what to check. */
    OFFLINE,

    /** GitHub would not answer now (its limit on checks, or a server error): try later. */
    BUSY,

    /** The answer, or the installed version, could not be read. */
    UNREADABLE,
}

class UpdateCheckException(val error: UpdateCheckError) : Exception(error.name)

/** The [UpdateCheckError] of a failed check; anything unexpected counts as unreadable. */
fun Throwable?.updateCheckError(): UpdateCheckError =
    (this as? UpdateCheckException)?.error ?: UpdateCheckError.UNREADABLE
