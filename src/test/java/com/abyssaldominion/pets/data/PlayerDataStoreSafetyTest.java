package com.abyssaldominion.pets.data;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlayerDataStoreSafetyTest {
    @TempDir Path dir;
    private AbyssalPetsPlugin plugin() {
        var plugin=mock(AbyssalPetsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        return plugin;
    }
    @Test void rejectedStartupReleasesTheMigrationLock() throws Exception {
        Files.createDirectories(dir.resolve("playerdata"));
        Files.writeString(dir.resolve("playerdata/legacy.yml"), "legacy fixture");
        assertThrows(IllegalStateException.class, () -> new PlayerDataStore(plugin()));
        try (var channel=FileChannel.open(dir.resolve(".pets-runtime.lock"), StandardOpenOption.WRITE)) {
            assertDoesNotThrow(() -> { try (var lock=channel.tryLock()) { assertNotNull(lock); } });
        }
    }
    @Test void interruptedMigrationCannotBeOpenedByTheRuntime() throws Exception {
        Files.writeString(dir.resolve(".pets-migration.json"), "{\"state\":\"staged\"}");
        var opened=new AtomicReference<PlayerDataStore>();
        try { assertThrows(IllegalStateException.class, () -> opened.set(new PlayerDataStore(plugin()))); }
        finally { if(opened.get()!=null)opened.get().shutdown(); }
        assertFalse(Files.exists(dir.resolve("pets.db")));
    }
}
