package com.apkcloner.app.core

import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlAttribute
import com.reandroid.arsc.chunk.xml.ResXmlElement
import com.reandroid.arsc.value.ValueType

object ManifestPatcher {

    const val LABEL_SUFFIX = " (Clon)"

    private val ROOT_REMOVABLE_ATTRS = setOf(
        "sharedUserId", "testOnly", "split",
        "isSplitRequired", "requiredSplitTypes", "splitTypes"
    )

    private val PERMISSION_TAGS = setOf(
        "permission", "permission-group", "permission-tree",
        "uses-permission", "uses-permission-sdk-23"
    )
    private val COMPONENT_TAGS = setOf("activity", "activity-alias", "service", "receiver", "provider")
    private val COMPONENT_PERMISSION_ATTRS =
        arrayOf("permission", "readPermission", "writePermission")

    fun patch(
        manifest: AndroidManifestBlock,
        oldPackage: String,
        newPackage: String,
        newLabel: String
    ): Map<String, String> {
        val identifiers = mutableMapOf(oldPackage to newPackage)
        // Resolve component class names against the ORIGINAL package before changing it.
        val components = manifest.recursiveElements()
        while (components.hasNext()) {
            val element = components.next()
            val attributes = when (element.name) {
                "application" -> listOf("name", "backupAgent", "manageSpaceActivity", "appComponentFactory")
                "activity" -> listOf("name", "parentActivityName")
                "activity-alias" -> listOf("name", "targetActivity", "parentActivityName")
                "service", "receiver", "provider", "instrumentation" -> listOf("name")
                else -> emptyList()
            }
            for (name in attributes) {
                val attr = element.searchAttributeByName(name) ?: continue
                if (attr.valueType == ValueType.STRING) {
                    attr.setValueAsString(resolveClassName(attr.valueAsString ?: continue, oldPackage))
                }
            }
        }
        manifest.setPackageName(newPackage)

        val root = manifest.manifestElement ?: manifest.documentElement
        root.removeAttributeIf(java.util.function.Predicate { attr ->
            attr != null && attr.name in ROOT_REMOVABLE_ATTRS
        })

        val appElement = manifest.applicationElement
        if (appElement != null) {
            appElement.removeAttributeIf(java.util.function.Predicate { attr ->
                attr != null && attr.name in ROOT_REMOVABLE_ATTRS
            })
            setLabel(appElement, newLabel)
        }

        val ownPermissions = mutableMapOf<String, String>()
        val declarations = manifest.recursiveElements()
        while (declarations.hasNext()) {
            val element = declarations.next()
            if (element.name in setOf("permission", "permission-tree", "permission-group")) {
                val value = element.searchAttributeByName("name")?.valueAsString ?: continue
                ownPermissions[value] = uniqueIdentifier(value, oldPackage, newPackage)
            }
        }
        identifiers.putAll(ownPermissions)
        val providers = manifest.recursiveElements()
        while (providers.hasNext()) {
            val element = providers.next()
            element.searchAttributeByName("authorities")?.valueAsString?.split(';')?.filter { it.isNotBlank() }?.forEach {
                identifiers[it] = uniqueIdentifier(it, oldPackage, newPackage)
            }
        }
        val iterator = manifest.recursiveElements()
        while (iterator.hasNext()) {
            val element = iterator.next()
            patchElement(element, oldPackage, newPackage, newLabel, ownPermissions)
        }

        removePlayMetadata(manifest)
        return identifiers
    }

    private fun patchElement(
        element: ResXmlElement,
        oldPackage: String,
        newPackage: String,
        newLabel: String,
        ownPermissions: Map<String, String>
    ) {
        val tag = element.name ?: return

        val authorities = element.searchAttributeByName(AndroidManifest.NAME_authorities)
        if (authorities != null) {
            authorities.valueAsString?.let { value ->
                authorities.setValueAsString(value.split(';').joinToString(";") {
                    if (it.isBlank()) it else uniqueIdentifier(it, oldPackage, newPackage)
                })
            }
        }

        when {
            tag in PERMISSION_TAGS -> {
                val nameAttr = element.searchAttributeByResourceId(AndroidManifest.ID_name)
                    ?: element.searchAttributeByName(AndroidManifest.NAME_name)
                element.searchAttributeByName("permissionGroup")?.let { group ->
                    ownPermissions[group.valueAsString]?.let { group.setValueAsString(it) }
                }
                if (nameAttr != null) {
                    val ownName = ownPermissions[nameAttr.valueAsString]
                    if (ownName != null) nameAttr.setValueAsString(ownName)
                    else replaceIfContains(nameAttr, oldPackage, newPackage)
                }
            }
            tag == "package" -> {
                val nameAttr = element.searchAttributeByResourceId(AndroidManifest.ID_name)
                    ?: element.searchAttributeByName(AndroidManifest.NAME_name)
                val value = nameAttr?.valueAsString
                if (nameAttr != null && value == oldPackage) {
                    nameAttr.setValueAsString(newPackage)
                }
            }
            tag in COMPONENT_TAGS || tag == "application" -> {
                for (attrName in COMPONENT_PERMISSION_ATTRS) {
                    val attr = element.searchAttributeByName(attrName)
                    if (attr != null) {
                        val ownName = ownPermissions[attr.valueAsString]
                        if (ownName != null) attr.setValueAsString(ownName)
                        else replaceIfContains(attr, oldPackage, newPackage)
                    }
                }
                if (tag == "activity" || tag == "activity-alias") {
                    setLabel(element, newLabel)
                }
            }
        }
    }

    /** Every globally registered identifier must differ from the installed source, including SDK namespaces. */
    fun uniqueIdentifier(value: String, oldPackage: String, newPackage: String): String {
        val replaced = replacePackageToken(value, oldPackage, newPackage)
        return if (replaced != value) replaced else "$value.$newPackage"
    }

    private fun setLabel(element: ResXmlElement, newLabel: String) {
        val labelAttr = element.searchAttributeByResourceId(AndroidManifest.ID_label)
            ?: element.getOrCreateAndroidAttribute(AndroidManifest.NAME_label, AndroidManifest.ID_label)
        labelAttr.setValueAsString(newLabel)
    }

    fun resolveClassName(value: String, originalPackage: String): String = when {
        value.startsWith(".") -> originalPackage + value
        value.isNotEmpty() && !value.contains('.') -> "$originalPackage.$value"
        else -> value
    }

    private fun replaceIfContains(attr: ResXmlAttribute, oldPackage: String, newPackage: String) {
        val value = attr.valueAsString ?: return
        val replaced = replacePackageToken(value, oldPackage, newPackage)
        if (replaced != value) {
            attr.setValueAsString(replaced)
        }
    }

    fun replacePackageToken(value: String, oldPackage: String, newPackage: String): String {
        if (oldPackage.isEmpty() || !value.contains(oldPackage)) return value
        val builder = StringBuilder(value.length + 8)
        var index = 0
        while (index <= value.length) {
            val found = value.indexOf(oldPackage, index)
            if (found < 0) {
                builder.append(value, index, value.length)
                break
            }
            val end = found + oldPackage.length
            val beforeOk = found == 0 || value[found - 1] in ".;"
            val afterOk = end == value.length || value[end] in ".;"
            builder.append(value, index, found)
            if (beforeOk && afterOk) {
                builder.append(newPackage)
            } else {
                builder.append(oldPackage)
            }
            index = end
        }
        return builder.toString()
    }

    private fun removePlayMetadata(manifest: AndroidManifestBlock) {
        val appElement = manifest.applicationElement ?: return
        appElement.removeElementsIf(java.util.function.Predicate { element ->
            if (element == null || element.name != AndroidManifest.TAG_meta_data) {
                return@Predicate false
            }
            val nameAttr = element.searchAttributeByResourceId(AndroidManifest.ID_name)
                ?: element.searchAttributeByName(AndroidManifest.NAME_name)
            val name = nameAttr?.valueAsString ?: return@Predicate false
            name.startsWith("com.android.vending.") ||
                name.startsWith("com.android.stamp.") ||
                name == "com.android.dynamic.apk.fused.modules"
        })
    }
}
