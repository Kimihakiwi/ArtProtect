package dev.kimihakiwi.artprotect;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ConfigUpgradeTest {
    @TempDir Path directory;
    private ByteArrayInputStream defaults(String text){return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));}
    @Test void mergeKeepsValuesAndComments()throws Exception{
        Path config=directory.resolve("config.yml");
        String original="# 기존 설정\nlogs: # keep\n  blocks: false\n  # user comment\n  extra: [1, 2]\nunknown: value\n";
        String template="logs:\n  blocks: true\n  # new default comment\n  natural: true\neconomy:\n  enabled: false\n";
        Files.writeString(config,original);
        assertEquals(2,ConfigUpgrade.merge(config,defaults(template)));
        String result=Files.readString(config);
        assertTrue(result.contains("blocks: false"));assertTrue(result.contains("# user comment"));assertTrue(result.contains("extra: [1, 2]"));
        assertTrue(result.contains("natural: true"));assertTrue(result.contains("# new default comment"));assertTrue(result.contains("unknown: value"));
        try(var files=Files.list(directory)){assertEquals(2,files.count());}
        assertEquals(0,ConfigUpgrade.merge(config,defaults(template)));
        assertEquals(result,Files.readString(config));
        try(var files=Files.list(directory)){assertEquals(2,files.count());}
    }
    @Test void incompatibleSectionPreserved()throws Exception{
        Path config=directory.resolve("config.yml");String original="logs: false\n";Files.writeString(config,original);
        assertThrows(IllegalStateException.class,()->ConfigUpgrade.merge(config,defaults("logs:\n  blocks: true\n")));
        assertEquals(original,Files.readString(config));
    }
}
