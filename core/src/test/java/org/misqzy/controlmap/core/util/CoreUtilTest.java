package org.misqzy.controlmap.core.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.misqzy.controlmap.core.ControlMapAPI;
import org.misqzy.controlmap.core.module.ControlMapRegistry;
import org.misqzy.controlmap.core.module.DebugInfo;
import org.misqzy.controlmap.core.module.SlicedCaptureSession;

class CoreUtilTest {
    @TempDir
    Path directory;

    @Test
    void writesAtomicallyAndRespectsReplaceExisting() throws Exception {
        Path file = directory.resolve("nested/test.txt");
        AtomicFiles.writeString(file, "first", false);
        assertEquals("first", Files.readString(file));
        assertThrows(FileAlreadyExistsException.class, () -> AtomicFiles.writeString(file, "second", false));

        AtomicFiles.writeString(file, "updated", true);
        assertEquals("updated", Files.readString(file));
    }

    @Test
    void expandsEscapedHtmlConditionalsAndMultiLocaleTemplates() {
        var renderer = new PopupTemplateRenderer(Map.of(
                "en", Map.of("bank", "Bank"),
                "ru", Map.of("bank", "Банк")
        ));
        var values = Map.of(
                "town", "A&B",
                "nation", "",
                "type", "Bank",
                "mayor", "<Alex>"
        );
        String html = renderer.expand("<b>{town}</b><br>Nation: {nation}{{#mayor}}<br>Mayor: {mayor}{{/mayor}}", values, true);
        assertEquals("<b>A&amp;B</b><br>Mayor: &lt;Alex&gt;", html);

        String multi = renderer.multiLocaleDetail("<b>{type}</b><br>{town}",
                Map.of("en", "<b>{type}</b><br>{town}", "ru", "<b>{type}</b><br>{town}"),
                "{type} · {town}", Map.of(), "Bank · A&B", values, "bank");
        assertTrue(multi.contains("class=\"control-map-popup\""));
        assertTrue(multi.contains("data-cm-locale=\"ru\" data-cm-label=\"Банк · A&amp;B\"><b>Банк</b><br>A&amp;B</template>"));
        assertFalse(multi.contains("<Alex>"));

        assertEquals("10", PopupTemplateRenderer.formatPrice(10.0));
        assertEquals("12.50", PopupTemplateRenderer.formatPrice(12.5));
        assertEquals("", PopupTemplateRenderer.formatPrice(-1.0));
        assertEquals("A&B {unknown}", renderer.expand("{town} {unknown}{{#zero}}X{{/zero}}{{#flag}}Y{{/flag}}",
                Map.of("town", "A&B", "zero", "0", "flag", "false"), false));
    }

    @Test
    void testsColorUtilDebugInfoOrderRegistryAndApiOwnership() throws Exception {
        assertTrue(ColorUtil.embeddedOpacity("not-a-color").isEmpty());
        assertEquals(1.0, ColorUtil.embeddedOpacity("#112233").orElseThrow(), 0.001);
        assertEquals(0.5, ColorUtil.embeddedOpacity("#11223380").orElseThrow(), 0.02);
        assertEquals(ColorUtil.ownerColor("Steve"), ColorUtil.ownerColor("steve"));
        assertEquals(0x80112233, ColorUtil.argb(0x112233, 0.5f) & 0xFEFFFFFF | 0x80000000);

        var ordered = new LinkedHashMap<String, String>();
        ordered.put("world", "overworld");
        ordered.put("nation", "Empire");
        ordered.put("plots", "12");
        var info = new DebugInfo("Alpha", "towny", ordered);
        assertEquals(List.of("world", "nation", "plots"), List.copyOf(info.details().keySet()));

        var registry = new ControlMapRegistry();
        var changes = new AtomicInteger();
        registry.setChangeListener(changes::incrementAndGet);
        assertThrows(IllegalArgumentException.class, () -> registry.registerSource("   ", () -> null));
        registry.registerSource("Custom ", () -> null);
        assertEquals(1, changes.get());
        assertTrue(registry.sourceFactories().containsKey("custom"));
        assertTrue(registry.unregisterSource("custom"));
        assertEquals(2, changes.get());
        assertFalse(registry.unregisterSource("custom"));

        Object ownerA = new Object();
        Object ownerB = new Object();
        var refreshes = new AtomicInteger();
        var rescans = new AtomicInteger();
        ControlMapAPI.bind(registry, ownerA, refreshes::incrementAndGet, rescans::incrementAndGet);
        try {
            assertTrue(ControlMapAPI.registry().isPresent());
            assertThrows(IllegalStateException.class, () -> ControlMapAPI.bind(registry, ownerB));
            assertTrue(ControlMapAPI.requestRefresh());
            assertTrue(ControlMapAPI.requestFullRescan());
            assertEquals(1, refreshes.get());
            assertEquals(1, rescans.get());
            ControlMapAPI.unbind(ownerB);
            assertTrue(ControlMapAPI.registry().isPresent());
        } finally {
            ControlMapAPI.unbind(ownerA);
        }
        assertTrue(ControlMapAPI.registry().isEmpty());
        assertFalse(ControlMapAPI.requestRefresh());

        // AtomicFiles leaves no temporary files behind.
        Path bytesTarget = directory.resolve("icon.bin");
        AtomicFiles.writeBytes(bytesTarget, new byte[]{1, 2, 3}, true);
        assertEquals(3, Files.readAllBytes(bytesTarget).length);
        try (var list = Files.list(directory)) {
            assertTrue(list.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
        }
    }

    @Test
    void testsWildcardMatcherHexRgbSlicedCaptureAndAsyncFileWriter() throws Exception {
        var patterns = WildcardMatcher.compile(List.of("spawn_*", "arena", "single_?"));
        assertTrue(WildcardMatcher.matchesAny(patterns, "spawn_market"));
        assertTrue(WildcardMatcher.matchesAny(patterns, "SINGLE_1"));
        assertFalse(WildcardMatcher.matchesAny(patterns, "wilderness"));
        assertFalse(WildcardMatcher.matchesAny(List.of(), "spawn"));

        assertEquals(0x112233, ColorUtil.parseHexRgb("#112233", 0));
        assertEquals(0x112233, ColorUtil.parseHexRgb("112233FF", 0));
        assertEquals(0xABCDEF, ColorUtil.parseHexRgb("invalid", 0xABCDEF));

        var items = List.of("a", "b", "c", "d", "e");
        var session = new SlicedCaptureSession<String, String>(items,
                item -> item.equals("c") ? null : item.toUpperCase(), true);
        assertFalse(session.advance(2, System.nanoTime() + 1_000_000_000L));
        assertFalse(session.advance(2, System.nanoTime() + 1_000_000_000L));
        assertTrue(session.advance(2, System.nanoTime() + 1_000_000_000L));
        @SuppressWarnings("unchecked")
        var finished = (SlicedCaptureSession.ListCapturedData<String>) session.finish();
        assertEquals(List.of("A", "B", "D", "E"), finished.items());
        assertEquals(4, finished.scannedEntities());
        assertTrue(finished.full());

        Path asyncTarget = directory.resolve("async/state.yaml");
        var writeCount = new AtomicInteger();
        var writer = new AsyncFileWriter("TestWriter", Logger.getLogger("CoreUtilTest"));
        for (int i = 1; i <= 5; i++) {
            final int v = i;
            writer.submitLatest(() -> {
                writeCount.incrementAndGet();
                try {
                    AtomicFiles.writeString(asyncTarget, "version: " + v + "\n", true);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        writer.flushAndClose();
        assertEquals("version: 5\n", Files.readString(asyncTarget));
        assertTrue(writeCount.get() >= 1 && writeCount.get() <= 5);

        var nameCache = new PlayerNameCache(64);
        var id1 = java.util.UUID.randomUUID();
        var id2 = java.util.UUID.randomUUID();
        var loaderCalls = new AtomicInteger();
        nameCache.put(id1, "Steve");
        assertEquals("Steve", nameCache.getCached(id1));
        assertEquals("Steve", nameCache.resolve(id1, ignored -> {
            loaderCalls.incrementAndGet();
            return "Other";
        }));
        assertEquals(0, loaderCalls.get());
        assertEquals("Alex", nameCache.resolve(id2, ignored -> {
            loaderCalls.incrementAndGet();
            return "Alex";
        }));
        assertEquals("Alex", nameCache.resolve(id2, ignored -> {
            loaderCalls.incrementAndGet();
            return "Again";
        }));
        assertEquals(1, loaderCalls.get());
        assertEquals("", nameCache.resolve(null, ignored -> "Never"));

        // Negative lookup does not permanently block a subsequent real name via put().
        var missingId = java.util.UUID.randomUUID();
        assertEquals(missingId.toString(), nameCache.resolve(missingId, ignored -> null));
        nameCache.put(missingId, "LateJoiner");
        assertEquals("LateJoiner", nameCache.getCached(missingId));

        // LRU eviction keeps cache bounded at capacity.
        var smallCache = new PlayerNameCache(64);
        for (int i = 0; i < 100; i++) {
            smallCache.put(java.util.UUID.randomUUID(), "Player" + i);
        }
        assertEquals(64, smallCache.size());
        smallCache.clear();
        assertEquals(0, smallCache.size());

        // ReflectiveAccess helpers.
        assertEquals(5, ReflectiveAccess.invokeNoArg("hello", "length"));
        assertEquals("ello", ReflectiveAccess.invokeWithArg("hello", "substring", int.class, 1));
        assertEquals(42.5, ReflectiveAccess.numberOrZero(42.5), 0.001);
        assertEquals("fallback", ReflectiveAccess.stringOrFallback("   ", "fallback"));

        // AsyncFileWriter post-close fallback runs synchronously without throwing.
        Path postCloseTarget = directory.resolve("async/post-close.yaml");
        writer.submitLatest(() -> {
            try {
                AtomicFiles.writeString(postCloseTarget, "after-close", true);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        assertEquals("after-close", Files.readString(postCloseTarget));

        // Unicode case-insensitive wildcards, consecutive star collapse, NaN/Inf prices, short AtomicFiles name.
        var unicodePatterns = WildcardMatcher.compile(List.of("город_*", "***тест***"));
        assertTrue(WildcardMatcher.matchesAny(unicodePatterns, "ГОРОД_Москва"));
        assertTrue(WildcardMatcher.matchesAny(unicodePatterns, "мой_ТЕСТ_1"));
        assertEquals("", PopupTemplateRenderer.formatPrice(Double.NaN));
        assertEquals("", PopupTemplateRenderer.formatPrice(Double.POSITIVE_INFINITY));
        assertEquals(1.0, ColorUtil.embeddedOpacity(" #112233 ").orElseThrow(), 0.001);
        Path shortName = directory.resolve("a");
        AtomicFiles.writeString(shortName, "ok", true);
        assertEquals("ok", Files.readString(shortName));

        // ReflectiveAccess on package-private/private implementation of a public interface.
        CharSequence privateImpl = new PrivateCharSeq("hello");
        assertEquals(5, ReflectiveAccess.invokeNoArg(privateImpl, "length"));
        assertEquals('e', ReflectiveAccess.invokeWithArg(privateImpl, "charAt", int.class, 1));
    }

    private static final class PrivateCharSeq implements CharSequence {
        private final String s;
        private PrivateCharSeq(String s) { this.s = s; }
        @Override public int length() { return s.length(); }
        @Override public char charAt(int index) { return s.charAt(index); }
        @Override public CharSequence subSequence(int start, int end) { return s.subSequence(start, end); }
        @Override public String toString() { return s; }
    }
}
