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
