package ru.khisamutdinov.rack;

import org.junit.jupiter.api.Test;
import java.util.concurrent.TimeoutException;
import static org.junit.jupiter.api.Assertions.*;

class OrderTest {
    @Test void input() {
        assertTrue(new OrderApi.Draft("RACK-1U",2,"Москва").valid());
        assertFalse(new OrderApi.Draft("../",2,"Москва").valid());
        assertFalse(new OrderApi.Draft("RACK-1U",0,"Москва").valid());
        assertFalse(new OrderApi.Draft("SW-48",1," ").valid());
    }
    @Test void retryPolicy() {
        assertTrue(OrderApi.transientError(new TimeoutException()));
        assertFalse(OrderApi.transientError(new IllegalArgumentException()));
    }
}
