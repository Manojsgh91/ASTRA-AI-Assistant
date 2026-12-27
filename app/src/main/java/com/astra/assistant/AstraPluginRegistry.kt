package com.astra.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Permission-aware built-in plugin registry. External services need separate adapters and consent. */
data class AstraPluginDescriptor(
    val id: String,
    val name: String,
    val description: String,
    val defaultEnabled: Boolean
)

object AstraPluginRegistry {
    private const val PREFS_NAME = "astra_plugin_settings"

    val builtIns = listOf(
        AstraPluginDescriptor("app_launcher", "Installed App Launcher",
            "Find and open an app already installed on this phone.", true),
        AstraPluginDescriptor("web_search", "Web Search Handoff",
            "Open a browser search for a query you explicitly ask ASTRA to search.", true)
    )

    fun isEnabled(context: Context, pluginId: String): Boolean {
        val descriptor = builtIns.firstOrNull { it.id == pluginId } ?: return false
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(pluginId, descriptor.defaultEnabled)
    }

    fun setEnabled(context: Context, pluginId: String, enabled: Boolean) {
        if (builtIns.none { it.id == pluginId }) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(pluginId, enabled).apply()
    }

    /** Banking and payment apps are excluded from both command launching and the visible app list. */
    fun isBlockedApp(packageName: String, label: String): Boolean {
        val identity = (packageName + " " + label).lowercase()
        val blockedTerms = listOf(
            "bank", "banking", "finance", "financial", "wallet",
            "payment", "payments", "pay", "upi", "paypal"
        )
        return blockedTerms.any { term ->
            Regex("(^|[^a-z])" + Regex.escape(term) + "([^a-z]|$)").containsMatchIn(identity)
        }
    }

    /** Handles explicit app and web commands; null lets normal AI chat continue. */
    fun handleUserCommand(context: Context, text: String): String? {
        val openMatch = Regex(
            "^\\s*(?:(?:hey\\s+)?(?:astra|nova)[,:]?\\s+)?(?:(?:please|could you|can you|would you|will you)\\s+)?(?:i want you to\\s+|i want to\\s+)?(?:open|launch|start|run|switch to|go to)\\s+(?:the\\s+)?(.+?)(?:\\s+for me)?[.!?]*\\s*$",
            RegexOption.IGNORE_CASE
        ).find(text)
        if (openMatch != null && isEnabled(context, "app_launcher")) {
            val requested = openMatch.groupValues[1].trim()
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val matches = context.packageManager.queryIntentActivities(launcherIntent, 0)
                .filter { it.activityInfo.packageName != context.packageName }
                .map { it.activityInfo.packageName to it.loadLabel(context.packageManager).toString() }
                .filterNot { (packageName, label) -> isBlockedApp(packageName, label) }
            val exact = matches.firstOrNull { it.second.equals(requested, ignoreCase = true) }
            val partial = matches.filter {
                it.second.contains(requested, ignoreCase = true) ||
                    requested.contains(it.second, ignoreCase = true)
            }
            val match = exact ?: partial.singleOrNull()
            if (match == null) {
                return if (partial.size > 1) {
                    "I found more than one app matching '$requested'. Please use its full app name in Settings."
                } else {
                    "I couldn't find an installed app named '$requested'. You can see available apps in Settings."
                }
            }
            val launch = context.packageManager.getLaunchIntentForPackage(match.first)
                ?: return "Android did not provide a launch action for ${match.second}."
            return try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                "Opening ${match.second}."
            } catch (error: Exception) {
                "Android could not open ${match.second}: ${error.message ?: "launch failed"}."
            }
        }

        val searchMatch = Regex(
            "^\\s*(?:please\\s+)?(?:search the web for|web search|search online for)\\s+(.+?)\\s*$",
            RegexOption.IGNORE_CASE
        ).find(text)
        if (searchMatch != null && isEnabled(context, "web_search")) {
            val query = searchMatch.groupValues[1].trim()
            return try {
                val intent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                "I've opened a browser search for: $query"
            } catch (error: Exception) {
                "I couldn't open the browser: ${error.message ?: "no browser available"}."
            }
        }
        return null
    }
}
