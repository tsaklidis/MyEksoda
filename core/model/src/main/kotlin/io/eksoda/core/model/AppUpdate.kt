package io.eksoda.core.model

/**
 * A release newer than the installed app, found by the update check in Settings. [url] is its
 * APK when [isApk], else its release page.
 */
public data class AppUpdate(val version: String, val url: String, val isApk: Boolean)
