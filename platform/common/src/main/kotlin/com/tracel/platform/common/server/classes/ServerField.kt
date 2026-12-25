package com.tracel.platform.common.server.classes

import com.tracel.api.Unstable

/**
 * Server fields the section paste reads, by name.
 *
 * None of this is `Paper` API. A Minecraft update that moves or renames one is fixed here.
 */
@Unstable
public enum class ServerField(public val id: String) {
    CHUNK_MAP("chunkMap"),
    HEIGHTMAPS("heightmaps"),
    CAPTURE_BLOCK_STATES("captureBlockStates"),
    CAPTURE_TREE_GENERATION("captureTreeGeneration"),
    CONTAINER_DATA("data"),
    NON_EMPTY_BLOCK_COUNT("nonEmptyBlockCount"),
    LAVA("LAVA"),
    RECORDS("records"),
    BY_TYPE("byType"),
    SET_DIRTY("setDirty"),
    DOWNSTREAM_NODES("downstreamNodes"),
}
