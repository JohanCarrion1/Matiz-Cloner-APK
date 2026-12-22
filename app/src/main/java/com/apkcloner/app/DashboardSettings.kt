package com.apkcloner.app

import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.InputFilter
import android.text.format.Formatter
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal class DashboardSettings(
    private val activity: MainActivity,
    private val preferences: DashboardPreferences,
    private val changed: (Boolean) -> Unit
) {
    fun show(command: DashboardAction): Boolean {
        when (command) {
            DashboardAction.PROFILE -> editProfile()
            DashboardAction.APPEARANCE -> appearance()
            DashboardAction.NOTIFICATIONS -> notifications()
            DashboardAction.LANGUAGE -> language()
            DashboardAction.ACCESSIBILITY -> accessibility()
            DashboardAction.PRIVACY -> privacy()
            DashboardAction.SECURITY -> security()
            DashboardAction.BACKUP -> activity.chooseBackup()
            DashboardAction.ABOUT -> about()
            DashboardAction.SIGN_OUT -> signOut()
            DashboardAction.CLONE_SETTINGS -> cloneSettings()
            else -> return false
        }
        return true
    }

    private fun dialog(title: String) = MaterialAlertDialogBuilder(activity).setTitle(title)

    private fun editProfile() {
        val input = EditText(activity).apply {
            hint = "Nombre del perfil"
            filters = arrayOf(InputFilter.LengthFilter(60))
            setSingleLine()
            setText(preferences.profile)
        }
        dialog("Mi perfil").setMessage("El perfil se guarda en este dispositivo.")
            .setView(input).setPositiveButton("Guardar") { _, _ ->
                preferences.profile = input.text.toString().trim()
                changed(false)
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun appearance() {
        val colors = arrayOf("Cian neón", "Azul profundo", "Turquesa")
        dialog("Apariencia · tema oscuro").setSingleChoiceItems(colors, colors.indexOf(preferences.colors)) { box, index ->
            preferences.colors = colors[index]
            box.dismiss()
            changed(true)
        }.setNegativeButton("Cerrar", null).show()
    }

    private fun notifications() {
        dialog("Notificaciones").setMultiChoiceItems(arrayOf("Avisos de clonación"), booleanArrayOf(preferences.notifications)) { _, _, enabled ->
            preferences.notifications = enabled
        }.setNeutralButton("Ajustes de Android") { _, _ ->
            activity.openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        }.setPositiveButton("Listo", null).show()
    }

    private fun language() {
        val languages = arrayOf("Español (Perú)", "Español (España)")
        dialog("Idioma").setSingleChoiceItems(languages, languages.indexOf(preferences.locale)) { box, index ->
            preferences.locale = languages[index]
            box.dismiss()
            changed(false)
        }.setNegativeButton("Cerrar", null).show()
    }

    private fun accessibility() {
        dialog("Accesibilidad").setMultiChoiceItems(arrayOf("Texto más grande", "Mayor contraste"),
            booleanArrayOf(preferences.largeText, preferences.highContrast)) { _, index, enabled ->
            if (index == 0) preferences.largeText = enabled else preferences.highContrast = enabled
        }.setPositiveButton("Aplicar") { _, _ -> changed(true) }
            .setNeutralButton("Ajustes de Android") { _, _ ->
                changed(true)
                activity.openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.show()
    }

    private fun privacy() {
        dialog("Privacidad").setMessage("APK Cloner guarda la biblioteca, el perfil y la configuración en este dispositivo. Los archivos salen de la aplicación al exportarlos, compartirlos o crear una copia. Puedes borrar un APK desde Mis APK o el perfil con Cerrar sesión.")
            .setPositiveButton("Aceptar", null)
            .setNeutralButton("Administrar almacenamiento") { _, _ -> activity.showStorage() }.show()
    }

    private fun security() {
        val keyguard = activity.getSystemService(KeyguardManager::class.java)
        dialog("Seguridad").setMessage(
            if (preferences.lock) "El bloqueo de APK Cloner está activado. Android verifica tu biometría o el PIN del dispositivo."
            else "Protege el acceso con la biometría o el PIN configurado en Android."
        ).setPositiveButton(if (preferences.lock) "Desactivar bloqueo" else "Activar bloqueo") { _, _ ->
            if (preferences.lock) {
                activity.authenticate(success = { preferences.lock = false; changed(false) })
            } else if (keyguard.isDeviceSecure) {
                activity.authenticate(success = { preferences.lock = true; changed(false) })
            } else activity.openSystem(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }.setNeutralButton("Seguridad de Android") { _, _ ->
            activity.openSystem(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }.setNegativeButton("Cerrar", null).show()
    }

    private fun cloneSettings() {
        dialog("Configuración de clonación").setMultiChoiceItems(arrayOf(
            "Compatibilidad avanzada al crear clones", "Avisos de clonación"
        ), booleanArrayOf(preferences.adaptCode, preferences.notifications)) { _, index, enabled ->
            if (index == 0) preferences.adaptCode = enabled else preferences.notifications = enabled
        }.setPositiveButton("Listo", null).setNeutralButton("Instalación") { _, _ ->
            activity.openSystem(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
        }.show()
    }

    private fun about() {
        dialog("APK Cloner · v${BuildConfig.VERSION_NAME}")
            .setMessage("Espacio personal para crear y administrar clones y archivos APK.\n\n${SigningIdentity.describe(activity)}")
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Ayuda y novedades") { _, _ ->
                activity.openSystem(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/JohanCarrion1/apk-cloner")))
            }.show()
    }

    private fun signOut() {
        dialog("Cerrar sesión").setMessage("Se quitará el nombre del perfil local. Tus clones y archivos APK se conservarán.")
            .setPositiveButton("Cerrar sesión") { _, _ ->
                preferences.profile = ""
                changed(false)
            }.setNegativeButton("Cancelar", null).show()
    }
}
