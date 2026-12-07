package dev.minecp.research;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StudiesCostTest {
    record Stack(String item, int amount) {}

    private static int firstShort(List<Stack> have, List<Predicate<Stack>> costs, List<Integer> counts) {
        return Studies.firstShort(have, Stack::amount, costs, counts);
    }

    @Test
    void overlappingCostsCountAnItemOnce() {
        Predicate<Stack> anyLog = s -> s.item().endsWith("_log"), oak = s -> s.item().equals("oak_log");
        List<Stack> have = List.of(new Stack("birch_log", 2), new Stack("oak_log", 10)); // taken in slot order, as paying does
        assertEquals(-1, firstShort(have, List.of(anyLog, oak), List.of(2, 10)), "the birch pays the first, the oak the second");
        assertEquals(1, firstShort(List.of(have.get(1), have.get(0)), List.of(anyLog, oak), List.of(2, 10)), "oak first in the chest: paying would take it");
        assertEquals(1, firstShort(have, List.of(anyLog, oak), List.of(12, 1)), "nothing left for the second");
        assertEquals(-1, firstShort(have, List.of(oak), List.of(10)));
        assertEquals(0, firstShort(have, List.of(oak), List.of(11)));
    }
}
