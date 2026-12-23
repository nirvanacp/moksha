package computer.nirvana.moksha.legacy

/**
 * Names from the retired framework that installed applets or saved website data still use. New code
 * never uses them.
 */
object LegacyNames {
    /** The bridge and network objects of page agents built with Moksha 0.10.0 and earlier. */
    const val BRIDGE = "__hackletBridge"
    const val NET = "__hackletNet"

    /** The start of the message types those agents exchange with the shell. */
    const val MESSAGE = "{\"type\":\"hacklet."

    /** The WebView profile of hosted applet screens. A profile cannot be renamed, only erased. */
    const val UI_PROFILE = "hacklet-ui"

    /** Where a hosted applet's own origin serves its revision folders and the files the user picked. */
    const val HOSTED_FILES = "/hacklet/"
    const val PICKED_FILES = "/hacklet-files/"

    /** Under the app's files: the folder where the retired CLI leaves development builds and imports. */
    const val IMPORT_DIRECTORY = "hacklet-import"

    /** The data scheme of the intents that open an applet, in home screen shortcuts made with Moksha 0.10.0 and earlier. */
    const val APPLET_SCHEME = "hacklet-applet"
}
