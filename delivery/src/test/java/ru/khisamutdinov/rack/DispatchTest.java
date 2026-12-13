package ru.khisamutdinov.rack;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.khisamutdinov.rack.Dispatch.Stage.*;

class DispatchTest {
    @Test void route() {
        assertTrue(DELIVERY_CREATED.allows(SORTING_HUB));
        assertTrue(SORTING_HUB.allows(IN_TRANSIT));
        assertTrue(IN_TRANSIT.allows(DELIVERED_SUCCESS));
    }
    @Test void invalidTransitions() {
        assertFalse(DELIVERY_CREATED.allows(IN_TRANSIT));
        assertFalse(DELIVERED_SUCCESS.allows(IN_TRANSIT));
        assertFalse(SORTING_HUB.allows(null));
    }
}
