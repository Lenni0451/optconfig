package net.lenni0451.optconfig;

import net.lenni0451.optconfig.annotations.Migrator;
import net.lenni0451.optconfig.annotations.OptConfig;
import net.lenni0451.optconfig.annotations.Option;
import net.lenni0451.optconfig.annotations.Section;
import net.lenni0451.optconfig.migrate.ConfigMigrator;
import net.lenni0451.optconfig.provider.ConfigProvider;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ConfigLoaderTest {

    @Test
    void nullSubSectionThrows() {
        ConfigLoader<NestedConfig> loader = new ConfigLoader<>(NestedConfig.class);
        assertThrows(NullPointerException.class, () -> loader.load(ConfigProvider.memory("""
                test: aaa
                subSection:
                """.getBytes(StandardCharsets.UTF_8), b -> {})));
    }

    @Test
    void nullSubSectionReset() throws Throwable {
        AtomicReference<String> saved = new AtomicReference<>();
        ConfigLoader<NestedConfig> loader = new ConfigLoader<>(NestedConfig.class);
        loader.getConfigOptions().setResetInvalidOptions(true);
        NestedConfig config = loader.load(ConfigProvider.memory("""
                test: aaa
                subSection:
                """.getBytes(StandardCharsets.UTF_8), b -> saved.set(new String(b, StandardCharsets.UTF_8)))).getConfigInstance();

        assertEquals("aaa", config.test);
        assertEquals("test", config.subSection.test);
        assertEquals("test", config.subSection.subSubSection.test);
        assertNotNull(saved.get());
        assertTrue(saved.get().contains("subSubSection:"));
    }

    @Test
    void invalidSubSectionThrows() {
        ConfigLoader<NestedConfig> loader = new ConfigLoader<>(NestedConfig.class);
        assertThrows(ClassCastException.class, () -> loader.load(ConfigProvider.memory("""
                test: aaa
                subSection: "hello"
                """.getBytes(StandardCharsets.UTF_8), b -> {})));
    }

    @Test
    void invalidSubSectionReset() throws Throwable {
        AtomicReference<String> saved = new AtomicReference<>();
        ConfigLoader<NestedConfig> loader = new ConfigLoader<>(NestedConfig.class);
        loader.getConfigOptions().setResetInvalidOptions(true);
        NestedConfig config = loader.load(ConfigProvider.memory("""
                test: aaa
                subSection: "hello"
                """.getBytes(StandardCharsets.UTF_8), b -> saved.set(new String(b, StandardCharsets.UTF_8)))).getConfigInstance();

        assertEquals("aaa", config.test);
        assertEquals("test", config.subSection.test);
        assertEquals("test", config.subSection.subSubSection.test);
        assertNotNull(saved.get());
        assertFalse(saved.get().contains("hello"));
        assertTrue(saved.get().contains("subSubSection:"));
    }

    @Test
    void migrationCreatingNewNestedSection() throws Throwable {
        NewNestedSectionMigrator.RUN_COUNT.set(0);
        AtomicReference<String> saved = new AtomicReference<>();
        ConfigLoader<MigratedNestedConfig> loader = new ConfigLoader<>(MigratedNestedConfig.class);
        MigratedNestedConfig config = loader.load(ConfigProvider.memory("""
                # Preserve me
                test: aaa
                oldFlat: migratedDeep
                """.getBytes(StandardCharsets.UTF_8), b -> saved.set(new String(b, StandardCharsets.UTF_8)))).getConfigInstance();

        assertEquals(1, NewNestedSectionMigrator.RUN_COUNT.get());
        assertEquals("aaa", config.test);
        assertEquals("migratedMid", config.subSection.test);
        assertEquals("migratedDeep", config.subSection.subSubSection.test);
        assertNotNull(saved.get());
        assertTrue(saved.get().contains("# Preserve me"));
        assertFalse(saved.get().contains("oldFlat"));
        assertTrue(saved.get().contains("migratedMid"));
        assertTrue(saved.get().contains("migratedDeep"));
        assertTrue(saved.get().contains("config-version: 2"));

        //Reloading the migrated YAML must not run the migrator again
        AtomicReference<String> resaved = new AtomicReference<>();
        MigratedNestedConfig reloaded = loader.load(ConfigProvider.memory(saved.get().getBytes(StandardCharsets.UTF_8), b -> resaved.set(new String(b, StandardCharsets.UTF_8)))).getConfigInstance();
        assertEquals(1, NewNestedSectionMigrator.RUN_COUNT.get());
        assertEquals("aaa", reloaded.test);
        assertEquals("migratedMid", reloaded.subSection.test);
        assertEquals("migratedDeep", reloaded.subSection.subSubSection.test);
        assertNull(resaved.get());
    }

    @Test
    void migrationConvertingScalarToNestedSection() throws Throwable {
        ScalarToSectionMigrator.RUN_COUNT.set(0);
        AtomicReference<String> saved = new AtomicReference<>();
        ConfigLoader<ScalarToSectionConfig> loader = new ConfigLoader<>(ScalarToSectionConfig.class);
        ScalarToSectionConfig config = loader.load(ConfigProvider.memory("""
                config-version: 1
                subSection: "legacy"
                """.getBytes(StandardCharsets.UTF_8), b -> saved.set(new String(b, StandardCharsets.UTF_8)))).getConfigInstance();

        assertEquals(1, ScalarToSectionMigrator.RUN_COUNT.get());
        assertEquals("legacy", config.subSection.test);
        assertEquals("legacy_sub", config.subSection.subSubSection.test);
        assertNotNull(saved.get());
        assertTrue(saved.get().contains("config-version: 2"));
        assertTrue(saved.get().contains("legacy_sub"));

        AtomicReference<String> resaved = new AtomicReference<>();
        ScalarToSectionConfig reloaded = loader.load(ConfigProvider.memory(saved.get().getBytes(StandardCharsets.UTF_8), b -> resaved.set(new String(b, StandardCharsets.UTF_8)))).getConfigInstance();
        assertEquals(1, ScalarToSectionMigrator.RUN_COUNT.get());
        assertEquals("legacy", reloaded.subSection.test);
        assertEquals("legacy_sub", reloaded.subSection.subSubSection.test);
        assertNull(resaved.get());
    }

    @Test
    void migrationWithInvalidNestedOptionAndReset() throws Throwable {
        AtomicReference<String> saved = new AtomicReference<>();
        ConfigLoader<InvalidMigratedNestedConfig> loader = new ConfigLoader<>(InvalidMigratedNestedConfig.class);
        loader.getConfigOptions().setResetInvalidOptions(true);
        InvalidMigratedNestedConfig config = loader.load(ConfigProvider.memory("""
                oldKey: hello
                """.getBytes(StandardCharsets.UTF_8), b -> saved.set(new String(b, StandardCharsets.UTF_8)))).getConfigInstance();

        assertEquals("hello", config.subSection.test);
        assertEquals(42, config.subSection.subSubSection.count);
        assertNotNull(saved.get());
        assertTrue(saved.get().contains("test: hello"));
        assertTrue(saved.get().contains("count: 42"));
        assertTrue(saved.get().contains("config-version: 2"));
    }


    @OptConfig
    private static class NestedConfig {
        @Option
        public String test = "test";

        @Option
        public SubSection subSection = new SubSection();

        @Section
        private static class SubSection {
            @Option
            public String test = "test";

            @Option
            public SubSubSection subSubSection = new SubSubSection();

            @Section
            private static class SubSubSection {
                @Option
                public String test = "test";
            }
        }
    }

    @OptConfig(version = 2)
    @Migrator(from = 1, to = 2, migrator = NewNestedSectionMigrator.class)
    private static class MigratedNestedConfig {
        @Option
        public String test = "test";

        @Option
        public SubSection subSection = new SubSection();

        @Section
        private static class SubSection {
            @Option
            public String test = "test";

            @Option
            public SubSubSection subSubSection = new SubSubSection();

            @Section
            private static class SubSubSection {
                @Option
                public String test = "test";
            }
        }
    }

    private static class NewNestedSectionMigrator implements ConfigMigrator {
        static final AtomicInteger RUN_COUNT = new AtomicInteger();

        @Override
        public void migrate(final int currentVersion, final Map<String, Object> loadedValues) {
            RUN_COUNT.incrementAndGet();
            Object oldFlat = loadedValues.remove("oldFlat");
            Map<String, Object> subSub = new LinkedHashMap<>();
            subSub.put("test", oldFlat);
            Map<String, Object> sub = new LinkedHashMap<>();
            sub.put("test", "migratedMid");
            sub.put("subSubSection", subSub);
            loadedValues.put("subSection", sub);
        }
    }

    @OptConfig(version = 2)
    @Migrator(from = 1, to = 2, migrator = ScalarToSectionMigrator.class)
    private static class ScalarToSectionConfig {
        @Option
        public SubSection subSection = new SubSection();

        @Section
        private static class SubSection {
            @Option
            public String test = "test";

            @Option
            public SubSubSection subSubSection = new SubSubSection();

            @Section
            private static class SubSubSection {
                @Option
                public String test = "test";
            }
        }
    }

    private static class ScalarToSectionMigrator implements ConfigMigrator {
        static final AtomicInteger RUN_COUNT = new AtomicInteger();

        @Override
        public void migrate(final int currentVersion, final Map<String, Object> loadedValues) {
            RUN_COUNT.incrementAndGet();
            String legacy = (String) loadedValues.get("subSection");
            Map<String, Object> subSub = new LinkedHashMap<>();
            subSub.put("test", legacy + "_sub");
            Map<String, Object> sub = new LinkedHashMap<>();
            sub.put("test", legacy);
            sub.put("subSubSection", subSub);
            loadedValues.put("subSection", sub);
        }
    }

    @OptConfig(version = 2)
    @Migrator(from = 1, to = 2, migrator = InvalidNestedMigrator.class)
    private static class InvalidMigratedNestedConfig {
        @Option
        public SubSection subSection = new SubSection();

        @Section
        private static class SubSection {
            @Option
            public String test = "test";

            @Option
            public SubSubSection subSubSection = new SubSubSection();

            @Section
            private static class SubSubSection {
                @Option
                public int count = 42;
            }
        }
    }

    private static class InvalidNestedMigrator implements ConfigMigrator {
        @Override
        public void migrate(final int currentVersion, final Map<String, Object> loadedValues) {
            Object oldKey = loadedValues.remove("oldKey");
            Map<String, Object> subSub = new LinkedHashMap<>();
            subSub.put("count", "notAnInt");
            Map<String, Object> sub = new LinkedHashMap<>();
            sub.put("test", oldKey);
            sub.put("subSubSection", subSub);
            loadedValues.put("subSection", sub);
        }
    }

}
