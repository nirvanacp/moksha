package computer.nirvana.moksha

import computer.nirvana.moksha.legacy.LegacyNames

/**
 * The names a page agent and the renderer share. A document gets exactly one bridge name, the one
 * its agent looks for: the agent removes that object before website scripts run, so a second name
 * would stay reachable for the website.
 */
class PageBridge private constructor(private val legacy: Boolean) {
    val name = if (legacy) LegacyNames.BRIDGE else BRIDGE

    /** `text` of a script written for the current names, for this agent's names. */
    fun script(text: String): String =
        if (legacy) text.replace(BRIDGE, LegacyNames.BRIDGE).replace(NET, LegacyNames.NET) else text

    /** A message for the agent. Only the shell's own transfers carry a name that differs. */
    fun outgoing(message: String): String = if (legacy) message.reprefixed(MESSAGE, LegacyNames.MESSAGE) else message

    /** A message from the agent, with the current names. */
    fun incoming(message: String): String = message.reprefixed(LegacyNames.MESSAGE, MESSAGE)

    /**
     * The agent to run in GeckoView's isolated world, whose bridge script sets the current names. An
     * extension installed by an earlier Moksha may still set the legacy ones itself.
     */
    fun isolated(agent: String): String = if (!legacy) agent else
        "window.${LegacyNames.BRIDGE} ??= window.$BRIDGE; window.${LegacyNames.NET} ??= window.$NET;\n$agent"

    private fun String.reprefixed(from: String, to: String) = if (startsWith(from)) to + substring(from.length) else this

    companion object {
        const val BRIDGE = "__mokshaBridge"
        const val NET = "__mokshaNet"

        /** The start of the shell's own messages to and from the agent, beside the host's protocol. */
        const val MESSAGE = "{\"type\":\"moksha."

        /** The names for the document that runs `agent`. Hosted applet screens have no agent and predate the current names. */
        @JvmStatic fun of(agent: String?) = PageBridge(agent == null || BRIDGE !in agent)
    }
}
