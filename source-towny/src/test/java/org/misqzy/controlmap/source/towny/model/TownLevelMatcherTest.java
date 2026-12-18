package org.misqzy.controlmap.source.towny.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;

import org.junit.jupiter.api.Test;

class TownLevelMatcherTest {
    @Test
    void extractsCleanTownTypeFromTownyPostfixAndPrefix() {
        assertEquals("Settlement", TownLevelMatcher.extractTownType(" (Settlement)", ""));
        assertEquals("Large Town", TownLevelMatcher.extractTownType(" §6(Large Town)", ""));
        assertEquals("Hamlet", TownLevelMatcher.extractTownType("", "&a[Hamlet]"));
        assertEquals("Мегаполис", TownLevelMatcher.extractTownType(" (Мегаполис)", ""));
        assertEquals("Empire", TownLevelMatcher.extractTownType(" &#FF5500(Empire)", ""));
        assertEquals("Citadel", TownLevelMatcher.extractTownType(" {#12AB34}[Citadel]", ""));
        assertEquals("", TownLevelMatcher.extractTownType("   ", null));
    }

    @Test
    void matchesByExactNameSlugNumericLevelOrPrefixedLevel() {
        var configured = Map.of(
                "hamlet", "hamlet.png",
                "large-town", "large_town.png",
                "деревня", "village_ru.png",
                "5", "level5.png",
                "level-7", "level7.png"
        );

        var byName = TownLevelMatcher.findMatch(2, "Hamlet", configured);
        assertNotNull(byName);
        assertEquals("hamlet", byName.key());
        assertEquals("hamlet.png", byName.value());

        var bySlug = TownLevelMatcher.findMatch(4, "Large Town", configured);
        assertNotNull(bySlug);
        assertEquals("large-town", bySlug.key());
        assertEquals("large_town.png", bySlug.value());

        var byLocalized = TownLevelMatcher.findMatch(3, "Деревня", configured);
        assertNotNull(byLocalized);
        assertEquals("village_ru.png", byLocalized.value());

        var byNumber = TownLevelMatcher.findMatch(5, "CustomUnmatchedName", configured);
        assertNotNull(byNumber);
        assertEquals("5", byNumber.key());
        assertEquals("level5.png", byNumber.value());

        var byPrefixed = TownLevelMatcher.findMatch(7, "", configured);
        assertNotNull(byPrefixed);
        assertEquals("level-7", byPrefixed.key());
        assertEquals("level7.png", byPrefixed.value());

        assertNull(TownLevelMatcher.findMatch(1, "Settlement", configured));
    }
}
