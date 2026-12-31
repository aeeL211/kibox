@file:JvmName("Features")

package aeeL.mods.natives

/**
 * Sends one feature value to native. The hook reads the stored value on every
 * call, so this only updates state and never installs or removes a hook.
 */
external fun change(featureNumber: Int, value: Int, enabled: Boolean)
