package com.mineserve.mobile.data

/** Normalizes whitespace only; valid Minecraft patch versions must never be rewritten. */
object MinecraftVersionNormalizer {
    fun forCore(core: ServerCore, version: String): String = version.trim()
}
