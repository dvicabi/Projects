package com.feurstagram.patches.clone

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchContext
import app.morphe.patcher.resource.PublicXmlManager
import app.morphe.patcher.resource.ResourceType
import org.w3c.dom.Element

/** Own launcher assets, added under new names without replacing Instagram resources. */
internal object CabessaBranding {
    const val ICON = "@mipmap/cabessa_social_launcher"

    private val files = listOf(
        "drawable/cabessa_social_foreground.xml",
        "mipmap-anydpi/cabessa_social_launcher.xml",
        "mipmap-anydpi-v26/cabessa_social_launcher.xml",
        "mipmap-anydpi-v33/cabessa_social_launcher.xml",
    )

    fun install(context: ResourcePatchContext) {
        val declarations = listOf(
            ResourceType.DRAWABLE to "cabessa_social_foreground",
            ResourceType.MIPMAP to "cabessa_social_launcher",
            ResourceType.COLOR to "cabessa_social_background",
        )
        for ((type, name) in declarations) {
            if (context.resourceIds.has(type, name))
                throw PatchException("Cabessa launcher resource already exists: $name")
        }
        // Allocate through Morphe's public-ID manager instead of relying on a
        // later scan of newly copied files. Existing type/name IDs stay fixed.
        val publicFile = context.get("res/values/public.xml")
        if (!publicFile.isFile) throw PatchException("Decoded public resource IDs are unavailable")
        PublicXmlManager(publicFile).use { ids ->
            val before = ids.getDefinedIds().toMap()
            for ((type, name) in declarations) {
                if (ids.idExists(type.value, name))
                    throw PatchException("Cabessa public resource already exists: $name")
                ids.createPublicId(type.value, name)
            }
            val after = ids.getDefinedIds()
            if (before.any { (name, id) -> after[name] != id })
                throw PatchException("Existing resource IDs changed during Cabessa registration")
            val assigned = declarations.map { (type, name) ->
                after[type.value to name] ?: throw PatchException("Cabessa resource ID was not allocated: $name")
            }
            if (assigned.toSet().size != declarations.size || assigned.any { it in before.values || it ushr 24 != 0x7f }
                || after.size != before.size + declarations.size)
                throw PatchException("Cabessa resource IDs collide with the original application")
        }
        // REAndroid determines the values type from the canonical filename.
        // Unlike aapt2, it cannot encode a color in cabessa_social_brand.xml.
        // Merge the one reviewed declaration into colors.xml, preserving all
        // original entries, rather than introducing an unknown resource type.
        val colorSource = CabessaBranding::class.java.classLoader
            .getResourceAsStream("cabessa-branding/values/cabessa_social_brand.xml")
            ?: throw PatchException("Cabessa launcher color asset is missing")
        colorSource.use { input ->
            context.document(input).use { source ->
                val sourceRoot = source.documentElement
                val declarations = sourceRoot.getElementsByTagName("color")
                if (sourceRoot.tagName != "resources" || declarations.length != 1)
                    throw PatchException("Cabessa launcher color declaration changed")
                val color = declarations.item(0) as Element
                if (color.getAttribute("name") != "cabessa_social_background"
                    || color.textContent.trim() != "#FF4A5DF9")
                    throw PatchException("Cabessa launcher color changed")
                context.document("res/values/colors.xml").use { target ->
                    if (target.documentElement.tagName != "resources")
                        throw PatchException("Original color resources are invalid")
                    target.documentElement.appendChild(target.importNode(color, true))
                }
            }
        }
        for (path in files) {
            val bytes = CabessaBranding::class.java.classLoader
                .getResourceAsStream("cabessa-branding/$path")?.use { it.readBytes() }
                ?: throw PatchException("Cabessa launcher asset is missing: $path")
            val destination = context.get("res/$path", false)
            if (destination.exists()) throw PatchException("Refusing to replace a launcher resource: $path")
            if (!destination.parentFile.isDirectory && !destination.parentFile.mkdirs())
                throw PatchException("Could not create Cabessa launcher resource directory")
            destination.writeBytes(bytes)
        }
    }

    fun applyIcon(component: Element) {
        component.setAttribute("android:icon", ICON)
        component.setAttribute("android:roundIcon", ICON)
    }
}
