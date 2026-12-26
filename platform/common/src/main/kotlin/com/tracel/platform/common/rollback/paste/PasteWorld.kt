package com.tracel.platform.common.rollback.paste

/**
 * A world as the section paste sees it. States are the server's own objects.
 */
public interface PasteWorld {
    public val level: Any

    public fun stateOf(data: String): Any?

    public fun textOf(state: Any): String

    public fun resend(cx: Int, cz: Int)

    public fun relight(cx: Int, cz: Int, cells: IntArray, from: Int, until: Int)
}
