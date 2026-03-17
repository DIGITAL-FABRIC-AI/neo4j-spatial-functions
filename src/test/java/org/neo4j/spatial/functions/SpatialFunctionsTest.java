/*
 * Copyright (c) 2026 Ashley Dunfield, Digital Fabric
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package org.neo4j.spatial.functions;

import org.junit.jupiter.api.*;
import org.neo4j.driver.*;
import org.neo4j.driver.types.Point;
import org.neo4j.harness.Neo4j;
import org.neo4j.harness.Neo4jBuilders;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for spatial algorithm functions.
 *
 * <p>Uses Neo4j test harness to run functions in an embedded Neo4j instance.
 * All tests use real Canadian coordinates and an Alberta bounding polygon
 * for realistic validation.</p>
 *
 * @author Ashley Dunfield
 */
class SpatialFunctionsTest {

    // Simplified Alberta bounding polygon (WKT: longitude latitude order)
    static final String ALBERTA_WKT =
            "POLYGON((-120.0 49.0, -110.0 49.0, -110.0 60.0, -120.0 60.0, -120.0 49.0))";

    // Saskatchewan bounding polygon (disjoint from Alberta for intersection tests)
    static final String SASKATCHEWAN_WKT =
            "POLYGON((-110.0 49.0, -101.0 49.0, -101.0 60.0, -110.0 60.0, -110.0 49.0))";

    // Polygon overlapping AB/SK border for intersection tests
    static final String BORDER_OVERLAP_WKT =
            "POLYGON((-112.0 52.0, -108.0 52.0, -108.0 54.0, -112.0 54.0, -112.0 52.0))";

    // Real coordinates
    static final double EDMONTON_LAT = 53.5461;
    static final double EDMONTON_LON = -113.4938;
    static final double CALGARY_LAT = 51.0447;
    static final double CALGARY_LON = -114.0719;
    static final double VANCOUVER_LAT = 49.2827;
    static final double VANCOUVER_LON = -123.1207;
    static final double REGINA_LAT = 50.4452;
    static final double REGINA_LON = -104.6189;

    private static Neo4j neo4j;
    private static Driver driver;

    @BeforeAll
    static void setUp() {
        neo4j = Neo4jBuilders.newInProcessBuilder()
                .withFunction(SpatialFunctions.class)
                .build();
        driver = GraphDatabase.driver(neo4j.boltURI());
    }

    @AfterAll
    static void tearDown() {
        driver.close();
        neo4j.close();
    }

    // ── withinPolygon Tests ─────────────────────────────────────────────────

    @Test
    @DisplayName("Edmonton (53.55, -113.49) is inside Alberta")
    void edmontonInsideAlberta() {
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", EDMONTON_LAT, "lon", EDMONTON_LON, "wkt", ALBERTA_WKT)
            ).single().get("result").asBoolean();
            assertTrue(result, "Edmonton should be inside Alberta");
        }
    }

    @Test
    @DisplayName("Calgary (51.04, -114.07) is inside Alberta")
    void calgaryInsideAlberta() {
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", CALGARY_LAT, "lon", CALGARY_LON, "wkt", ALBERTA_WKT)
            ).single().get("result").asBoolean();
            assertTrue(result, "Calgary should be inside Alberta");
        }
    }

    @Test
    @DisplayName("Vancouver (49.28, -123.12) is outside Alberta")
    void vancouverOutsideAlberta() {
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", VANCOUVER_LAT, "lon", VANCOUVER_LON, "wkt", ALBERTA_WKT)
            ).single().get("result").asBoolean();
            assertFalse(result, "Vancouver should NOT be inside Alberta");
        }
    }

    @Test
    @DisplayName("Regina (50.45, -104.62) is outside Alberta (in Saskatchewan)")
    void reginaOutsideAlberta() {
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", REGINA_LAT, "lon", REGINA_LON, "wkt", ALBERTA_WKT)
            ).single().get("result").asBoolean();
            assertFalse(result, "Regina should NOT be inside Alberta");
        }
    }

    @Test
    @DisplayName("Null point returns null")
    void nullPointReturnsNull() {
        try (Session session = driver.session()) {
            Value result = session.run(
                    "RETURN spatial.algo.withinPolygon(null, $wkt) AS result",
                    Map.of("wkt", ALBERTA_WKT)
            ).single().get("result");
            assertTrue(result.isNull(), "null point should return null");
        }
    }

    @Test
    @DisplayName("Null polygon WKT returns null")
    void nullPolygonReturnsNull() {
        try (Session session = driver.session()) {
            Value result = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), null) AS result",
                    Map.of("lat", EDMONTON_LAT, "lon", EDMONTON_LON)
            ).single().get("result");
            assertTrue(result.isNull(), "null polygon should return null");
        }
    }

    @Test
    @DisplayName("Coordinate order is not swapped — Vancouver west of Alberta boundary")
    void coordinateOrderNotSwapped() {
        // Vancouver longitude (-123) is west of Alberta's western boundary (-120).
        // If lat/lon were swapped, the point (49.28, -123.12) would be interpreted
        // as (lon=-49.28, lat=123.12) which would produce unpredictable results.
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", VANCOUVER_LAT, "lon", VANCOUVER_LON, "wkt", ALBERTA_WKT)
            ).single().get("result").asBoolean();
            assertFalse(result, "Coordinate order test: Vancouver must be outside Alberta");
        }
    }

    // ── intersectsPolygon Tests ─────────────────────────────────────────────

    @Test
    @DisplayName("Border-overlap polygon intersects Alberta")
    void borderOverlapIntersectsAlberta() {
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.intersectsPolygon($a, $b) AS result",
                    Map.of("a", BORDER_OVERLAP_WKT, "b", ALBERTA_WKT)
            ).single().get("result").asBoolean();
            assertTrue(result, "Border overlap polygon should intersect Alberta");
        }
    }

    @Test
    @DisplayName("Border-overlap polygon intersects Saskatchewan")
    void borderOverlapIntersectsSaskatchewan() {
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.intersectsPolygon($a, $b) AS result",
                    Map.of("a", BORDER_OVERLAP_WKT, "b", SASKATCHEWAN_WKT)
            ).single().get("result").asBoolean();
            assertTrue(result, "Border overlap polygon should intersect Saskatchewan");
        }
    }

    @Test
    @DisplayName("Alberta and disjoint Vancouver-area polygon do not intersect")
    void disjointPolygonsDoNotIntersect() {
        String vancouverArea =
                "POLYGON((-124.0 49.0, -122.0 49.0, -122.0 50.0, -124.0 50.0, -124.0 49.0))";
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "RETURN spatial.algo.intersectsPolygon($a, $b) AS result",
                    Map.of("a", ALBERTA_WKT, "b", vancouverArea)
            ).single().get("result").asBoolean();
            assertFalse(result, "Alberta and Vancouver-area polygon should not intersect");
        }
    }

    @Test
    @DisplayName("Null WKT in intersection returns null")
    void nullIntersectionReturnsNull() {
        try (Session session = driver.session()) {
            Value result = session.run(
                    "RETURN spatial.algo.intersectsPolygon(null, $b) AS result",
                    Map.of("b", ALBERTA_WKT)
            ).single().get("result");
            assertTrue(result.isNull());
        }
    }

    // ── buffer Tests ────────────────────────────────────────────────────────

    @Test
    @DisplayName("Buffer of a point returns a POLYGON WKT string")
    void bufferReturnsPolygonWkt() {
        String pointWkt = "POINT(-113.4938 53.5461)";
        try (Session session = driver.session()) {
            String result = session.run(
                    "RETURN spatial.algo.buffer($wkt, $dist) AS result",
                    Map.of("wkt", pointWkt, "dist", 1000.0)
            ).single().get("result").asString();
            assertTrue(result.startsWith("POLYGON"),
                    "Buffer of a point should produce a POLYGON, got: " + result.substring(0, Math.min(50, result.length())));
        }
    }

    @Test
    @DisplayName("Buffered point contains the original point")
    void bufferedPointContainsOrigin() {
        String pointWkt = "POINT(-113.4938 53.5461)";
        try (Session session = driver.session()) {
            boolean result = session.run(
                    "WITH spatial.algo.buffer($wkt, $dist) AS buffered " +
                            "RETURN spatial.algo.withinPolygon(" +
                            "  point({latitude: 53.5461, longitude: -113.4938}), buffered) AS result",
                    Map.of("wkt", pointWkt, "dist", 1000.0)
            ).single().get("result").asBoolean();
            assertTrue(result, "Original point should be inside its own buffer");
        }
    }

    @Test
    @DisplayName("Null buffer inputs return null")
    void nullBufferReturnsNull() {
        try (Session session = driver.session()) {
            Value result = session.run(
                    "RETURN spatial.algo.buffer(null, 1000.0) AS result"
            ).single().get("result");
            assertTrue(result.isNull());
        }
    }

    // ── envelope Tests ──────────────────────────────────────────────────────

    @Test
    @DisplayName("Envelope of Alberta polygon returns correct bounds")
    void envelopeOfAlberta() {
        try (Session session = driver.session()) {
            var record = session.run(
                    "RETURN spatial.algo.envelope($wkt) AS env",
                    Map.of("wkt", ALBERTA_WKT)
            ).single();
            Map<String, Object> env = record.get("env").asMap();

            assertEquals(-120.0, (double) env.get("minLon"), 0.001);
            assertEquals(49.0, (double) env.get("minLat"), 0.001);
            assertEquals(-110.0, (double) env.get("maxLon"), 0.001);
            assertEquals(60.0, (double) env.get("maxLat"), 0.001);
        }
    }

    @Test
    @DisplayName("Null envelope input returns null")
    void nullEnvelopeReturnsNull() {
        try (Session session = driver.session()) {
            Value result = session.run(
                    "RETURN spatial.algo.envelope(null) AS result"
            ).single().get("result");
            assertTrue(result.isNull());
        }
    }

    // ── pointToPolygonDistance Tests ─────────────────────────────────────────

    @Test
    @DisplayName("Edmonton inside Alberta has distance 0")
    void distanceInsidePolygonIsZero() {
        try (Session session = driver.session()) {
            double result = session.run(
                    "RETURN spatial.algo.pointToPolygonDistance(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", EDMONTON_LAT, "lon", EDMONTON_LON, "wkt", ALBERTA_WKT)
            ).single().get("result").asDouble();
            assertEquals(0.0, result, 0.001,
                    "Point inside polygon should have distance 0");
        }
    }

    @Test
    @DisplayName("Vancouver outside Alberta has positive distance")
    void distanceOutsidePolygonIsPositive() {
        try (Session session = driver.session()) {
            double result = session.run(
                    "RETURN spatial.algo.pointToPolygonDistance(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", VANCOUVER_LAT, "lon", VANCOUVER_LON, "wkt", ALBERTA_WKT)
            ).single().get("result").asDouble();
            assertTrue(result > 0,
                    "Vancouver should have positive distance to Alberta boundary");
            // Vancouver is ~3° west of Alberta boundary (-123 vs -120) ≈ 333+ km
            assertTrue(result > 100_000,
                    "Distance should be > 100 km, got " + result + " m");
        }
    }

    @Test
    @DisplayName("Null distance inputs return null")
    void nullDistanceReturnsNull() {
        try (Session session = driver.session()) {
            Value result = session.run(
                    "RETURN spatial.algo.pointToPolygonDistance(null, $wkt) AS result",
                    Map.of("wkt", ALBERTA_WKT)
            ).single().get("result");
            assertTrue(result.isNull());
        }
    }

    // ── MultiPolygon Support ────────────────────────────────────────────────

    @Test
    @DisplayName("withinPolygon works with MULTIPOLYGON WKT")
    void withinMultiPolygon() {
        // Two disjoint polygons: one around Edmonton, one around Calgary
        String multiPoly = "MULTIPOLYGON(((" +
                "-114.0 53.0, -113.0 53.0, -113.0 54.0, -114.0 54.0, -114.0 53.0" +
                ")),((" +
                "-115.0 50.5, -113.5 50.5, -113.5 51.5, -115.0 51.5, -115.0 50.5" +
                ")))";
        try (Session session = driver.session()) {
            // Edmonton is in the first polygon
            boolean edmonton = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", EDMONTON_LAT, "lon", EDMONTON_LON, "wkt", multiPoly)
            ).single().get("result").asBoolean();
            assertTrue(edmonton, "Edmonton should be inside the multipolygon");

            // Calgary is in the second polygon
            boolean calgary = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", CALGARY_LAT, "lon", CALGARY_LON, "wkt", multiPoly)
            ).single().get("result").asBoolean();
            assertTrue(calgary, "Calgary should be inside the multipolygon");

            // Vancouver is outside both
            boolean vancouver = session.run(
                    "RETURN spatial.algo.withinPolygon(" +
                            "point({latitude: $lat, longitude: $lon}), $wkt) AS result",
                    Map.of("lat", VANCOUVER_LAT, "lon", VANCOUVER_LON, "wkt", multiPoly)
            ).single().get("result").asBoolean();
            assertFalse(vancouver, "Vancouver should NOT be inside the multipolygon");
        }
    }
}
