package dev.gaphunter.ansiblecompanion.licensing

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.Project
import dev.gaphunter.ansiblecompanion.completion.CheckLicense
import org.jetbrains.annotations.TestOnly

/**
 * The ansible-core 2.20 migration check is Pro, so without a license it reports nothing in the editor and a free user
 * would never learn it exists. The first time a project uses a deprecated fact variable, one notification says so: once
 * per project and plugin version, never on a timer and never for a project that doesn't use one.
 */
object MigrationProNotice {
    private const val GROUP_ID = "Ansible Companion"
    private const val PLUGIN_ID = "dev.gaphunter.ansiblecompanion"

    /** The plugin version the notice was last shown for, per project. */
    private const val SHOWN_FOR_VERSION_KEY = "dev.gaphunter.ansiblecompanion.migrationNotice.shownForVersion"

    /** Replaceable so a test can play an update. */
    @Volatile
    internal var pluginVersion: () -> String =
        { PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))?.version ?: "unknown" }

    fun alreadyShown(project: Project): Boolean =
        PropertiesComponent.getInstance(project).getValue(SHOWN_FOR_VERSION_KEY) == pluginVersion()

    /**
     * Shows the notice unless this project already had it for this version. Safe to call from a highlighting thread:
     * the check and the stamp happen under one lock, so two files highlighted at once show it once.
     */
    @Synchronized
    fun showOnce(project: Project, variable: String) {
        if (project.isDisposed || alreadyShown(project)) return
        PropertiesComponent.getInstance(project).setValue(SHOWN_FOR_VERSION_KEY, pluginVersion())

        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(
                "Ansible Companion",
                "This project uses top-level fact variables such as '$variable', which ansible-core 2.20 deprecates " +
                    "(INJECT_FACTS_AS_VARS defaults to False in 2.24). The migration check in Ansible Companion Pro " +
                    "marks each one in the editor and replaces it with its ansible_facts form.",
                NotificationType.INFORMATION,
            )
        notification.addAction(NotificationAction.createSimpleExpiring("Try Pro") {
            CheckLicense.requestLicense("The ansible-core 2.20 migration check is part of Ansible Companion Pro.")
        })
        notification.notify(project)
    }

    @TestOnly
    fun reset(project: Project) {
        PropertiesComponent.getInstance(project).unsetValue(SHOWN_FOR_VERSION_KEY)
    }
}
