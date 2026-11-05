package com.apkcloner.app.core

import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.TableBlock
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
    private val COMPONENT_TAGS = setOf("activity", "service", "receiver", "provider")
    private val COMPONENT_PERMISSION_ATTRS =
        arrayOf("permission", "readPermission", "writePermission")

    fun patch(
        manifest: AndroidManifestBlock,
        table: TableBlock?,
        oldPackage: String,
        newPackage: String,
        newLabel: String
    ) {
        manifest.setPackageName(newPackage)

        val root = manifest.manifestElement ?: manifest.documentElement
        root.removeAttributeIf(java.util.function.Predicate { attr ->
            attr != null && attr.name in ROOT_REMOVABLE_ATTRS
        })

        val appElement = manifest.applicationElement
        if (appElement != null) {
            appElement.removeAttributeIf(java.util.function.Predicate { attr ->
                attr != null && attr.name == "testOnly"
            })
            setLabel(appElement, newLabel)
        }

        val iterator = manifest.recursiveElements()
        while (iterator.hasNext()) {
            val element = iterator.next()
            patchElement(element, table, oldPackage, newPackage, newLabel)
        }

        removePlayMetadata(manifest)
    }

    private fun patchElement(
        element: ResXmlElement,
        table: TableBlock?,
        oldPackage: String,
        newPackage: String,
        newLabel: String
    ) {
        val tag = element.name ?: return

        val authorities = element.searchAttributeByName(AndroidManifest.NAME_authorities)
        if (authorities != null) {
            replaceIfContains(authorities, oldPackage, newPackage)
        }

        when {
            tag in PERMISSION_TAGS -> {
                val nameAttr = element.searchAttributeByResourceId(AndroidManifest.ID_name)
                    ?: element.searchAttributeByName(AndroidManifest.NAME_name)
                if (nameAttr != null) {
                    replaceIfContains(nameAttr, oldPackage, newPackage)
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
            tag in COMPONENT_TAGS -> {
                for (attrName in COMPONENT_PERMISSION_ATTRS) {
                    val attr = element.searchAttributeByName(attrName)
                    if (attr != null) {
                        replaceIfContains(attr, oldPackage, newPackage)
                    }
                }
                if (tag == "activity") {
                    patchInlineLabel(element, table, newLabel)
                }
            }
        }
    }

    private fun setLabel(element: ResXmlElement, newLabel: String) {
        val labelAttr = element.searchAttributeByResourceId(AndroidManifest.ID_label)
            ?: element.searchAttributeByName(AndroidManifest.NAME_label) ?: return
        labelAttr.setValueAsString(newLabel)
    }

    private fun patchInlineLabel(
        element: ResXmlElement,
        table: TableBlock?,
        newLabel: String
    ) {
        val labelAttr = element.searchAttributeByResourceId(AndroidManifest.ID_label)
            ?: element.searchAttributeByName(AndroidManifest.NAME_label) ?: return
        when (labelAttr.valueType) {
            ValueType.STRING -> {
                val current = labelAttr.valueAsString ?: return
                if (!current.endsWith(LABEL_SUFFIX)) {
                    labelAttr.setValueAsString(current + LABEL_SUFFIX)
                }
            }
            ValueType.REFERENCE -> {
                val resolved = resolveString(table, labelAttr.data) ?: return
                val base = resolved.removeSuffix(LABEL_SUFFIX)
                labelAttr.setValueAsString(base + LABEL_SUFFIX)
            }
            else -> Unit
        }
    }

    private fun resolveString(table: TableBlock?, resId: Int): String? {
        if (table == null || resId == 0) return null
        return try {
            val resourceEntry = table.getResource(resId) ?: return null
            val entry = resourceEntry.get() ?: resourceEntry.any() ?: return null
            entry.valueAsString
        } catch (e: Exception) {
            null
        }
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
            val beforeOk = found == 0 || value[found - 1] == '.'
            val afterOk = end == value.length || value[end] == '.'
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
