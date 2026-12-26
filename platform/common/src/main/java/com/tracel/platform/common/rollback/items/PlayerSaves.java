package com.tracel.platform.common.rollback.items;

import com.tracel.platform.common.shadow.chunk.Reach;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * The files the server keeps its players in.
 */
final class PlayerSaves {
    private PlayerSaves() {
    }

    /**
     * When the file of {@code player} was last written, {@code null} if there is
     * none or no telling.
     */
    static Long savedAt(Object level, UUID player) {
        try {
            Class<?> resource = Class.forName("net.minecraft.world.level.storage.LevelResource");
            Method folder = Class.forName("net.minecraft.server.MinecraftServer").getMethod("getWorldPath", resource);
            Object server = Reach.call(Class.forName("net.minecraft.server.level.ServerLevel").getMethod("getServer"), level);
            Path saves = (Path) Reach.call(folder, server, resource.getField("PLAYER_DATA_DIR").get(null));
            return Files.getLastModifiedTime(saves.resolve(player + ".dat")).toMillis();
        } catch (ReflectiveOperationException | IOException missing) {
            return null;
        }
    }
}
