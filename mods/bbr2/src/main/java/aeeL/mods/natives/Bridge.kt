@file:JvmName("Bridge")

package aeeL.mods.natives

import android.content.Context
import android.widget.TextView

/**
 * Kotlin face of the menu side of `libbbr2mod.so`. Method names and signatures
 * must match the RegisterNatives table in `menu/setup.cpp`, so this file keeps
 * the JVM class name `aeeL.mods.natives.Bridge`.
 */
external fun init(context: Context, title: TextView, subtitle: TextView)

external fun loadIcon(): String

external fun loadIconSource(): String

external fun loadFeatureList(): Array<String>

external fun loadSettingsList(): Array<String>

external fun isGameLibraryLoaded(): Boolean

external fun loadPlayerList(): String

external fun loadPlayerPosition(): String

external fun kickPlayer(key: String, name: String, permanent: Boolean): Boolean

external fun takeoverHost(name: String): Boolean

external fun disbandRoom(): Boolean

external fun copyPlayerSkin(key: String, name: String): Boolean

external fun copyPlayerAvatar(key: String, name: String): Boolean

external fun visitPlayer(key: String, name: String): Boolean

external fun followPlayer(key: String, name: String): Boolean

external fun stopFollowPlayer(): Boolean

external fun explosionAura(key: String, name: String, heavy: Boolean): Boolean

external fun stopExplosionAura(): Boolean
