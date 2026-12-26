package com.tracel.platform.common.integration.coreprotect.translate

/**
 * What a block entity carried that its block state does not say.
 */
public sealed interface BlockDetail {
    /**
     * Both sides of a sign: eight lines, front first, the way a client would show them with `§` codes.
     */
    public class Sign(
        public val lines: List<String>,
        public val color: Int,
        public val colorBack: Int,
        public val glowing: Boolean,
        public val glowingBack: Boolean,
        public val waxed: Boolean,
    ) : BlockDetail

    public class Command(public val command: String) : BlockDetail

    public class Banner(public val patterns: List<Map<*, *>>) : BlockDetail

    public class Head(public val owner: String?, public val skin: String?) : BlockDetail

    public class Spawner(public val entity: String) : BlockDetail
}
