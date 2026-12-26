package com.shortdrama;

import com.shortdrama.utils.TrafficCountry;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class TrafficCountryTest {
    @Test void countryUsesTheSameAddressAsTheStoredVisit() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("8.8.8.8");
        request.addHeader("CF-Connecting-IP", "223.5.5.5");
        request.addHeader("CF-IPCountry", "CN");
        assertEquals("US", TrafficCountry.fromRequest(request));
        request.setRemoteAddr("223.5.5.5");
        assertEquals("CN", TrafficCountry.fromRequest(request));
        request.setRemoteAddr("2001:4860:4860::8888");
        assertEquals("CA", TrafficCountry.fromRequest(request)); // Range in the bundled 2026-12 edition.
        request.setRemoteAddr("127.0.0.1");
        assertNull(TrafficCountry.fromRequest(request));
    }

    @Test void missingOrInvalidCountryNeverFabricatesALocation() {
        assertNull(TrafficCountry.fromRequest(null));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("CF-IPCountry", "US");
        request.addHeader("X-Forwarded-For", "8.8.8.8");
        request.setRemoteAddr("invalid-address");
        assertNull(TrafficCountry.fromRequest(request));
        for(String code : new String[]{"", "XX", "T1", "ZZ", "USA", "<script>"}) {
            assertNull(TrafficCountry.normalize(code));
            assertEquals("未知", TrafficCountry.displayName(code));
        }
        assertEquals("未知", TrafficCountry.displayName(null));
    }

    @Test void countriesAreDisplayedInChinese() {
        assertEquals("美国", TrafficCountry.displayName("US"));
        assertEquals("英国", TrafficCountry.displayName("gb"));
        assertEquals("日本", TrafficCountry.displayName("JP"));
    }
}
