package com.feurstagram.patches.clone

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchContext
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
        "values/cabessa_social_brand.xml",
    )

    fun install(context: ResourcePatchContext) {
        for ((type, name) in listOf(
            ResourceType.DRAWABLE to "cabessa_social_foreground",
            ResourceType.MIPMAP to "cabessa_social_launcher",
            ResourceType.COLOR to "cabessa_social_background",
        )) {
            if (context.resourceIds.has(type, name))
                throw PatchException("Cabessa launcher resource already exists: $name")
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
