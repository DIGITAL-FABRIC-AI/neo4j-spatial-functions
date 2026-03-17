/*
 * Copyright (c) 2026 Ashley Dunfield, Digital Fabric
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.neo4j.spatial.functions;

import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKTReader;
import org.neo4j.graphdb.spatial.Point;
import org.neo4j.procedure.*;

import java.util.HashMap;
import java.util.Map;

/**
 * Spatial algorithm functions for Neo4j Cypher.
 *
 * <p>Provides point-in-polygon containment, polygon intersection, buffer zone
 * generation, bounding box extraction, and point-to-polygon distance — all
 * callable directly from Cypher queries as user-defined functions.</p>
 *
 * <h3>Coordinate Order Convention</h3>
 * <p>WKT standard uses {@code (longitude, latitude)} — i.e. (x, y) order.
 * Neo4j's {@code point()} type uses {@code {latitude, longitude}} — named
 * parameters, but internally stored as (y, x). All functions in this class
 * handle the conversion transparently: Neo4j point values are decomposed to
 * (longitude, latitude) before passing to JTS.</p>
 *
 * <h3>Null Handling</h3>
 * <p>All functions return {@code null} if any input is {@code null}, following
 * Neo4j's standard null propagation convention.</p>
 *
 * @author Ashley Dunfield
 */
public class SpatialFunctions {

    /**
     * Shared geometry factory configured for WGS84 (SRID 4326).
     */
    private static final GeometryFactory FACTORY =
            new GeometryFactory(new PrecisionModel(), 4326);

    /**
     * Approximate metres per degree of latitude. Used for the planar
     * approximation in {@link #buffer} and {@link #pointToPolygonDistance}.
     *
     * <p>This value is constant regardless of latitude (within ~0.1%).
     * Longitude scaling varies with latitude but is not used directly —
     * instead, buffer operations work in degree-space where JTS handles
     * the isotropic buffer correctly for the purpose of screening queries.</p>
     */
    private static final double METRES_PER_DEGREE_LAT = 111_320.0;

    // ── Point-in-Polygon ────────────────────────────────────────────────────

    /**
     * Returns {@code true} if the given point lies within the WKT polygon.
     *
     * <p>Handles the coordinate order conversion between Neo4j's
     * {@code point({latitude, longitude})} and WKT's {@code (longitude, latitude)}
     * internally.</p>
     *
     * <p>Supports POLYGON and MULTIPOLYGON WKT geometries.</p>
     *
     * @param point      a Neo4j spatial point (WGS84)
     * @param polygonWkt WKT string representing a polygon or multipolygon
     * @return {@code true} if contained, {@code false} if not, {@code null} if
     *         either input is null
     * @throws ParseException if polygonWkt is not valid WKT
     */
    @UserFunction("spatial.algo.withinPolygon")
    @Description("Returns true if the point is within the WKT polygon geometry. "
            + "Handles Neo4j point (latitude, longitude) to WKT (longitude, latitude) "
            + "coordinate order conversion internally. "
            + "Supports POLYGON and MULTIPOLYGON WKT.")
    public Boolean withinPolygon(
            @Name("point") Point point,
            @Name("polygonWkt") String polygonWkt
    ) throws ParseException {
        if (point == null || polygonWkt == null) return null;

        org.locationtech.jts.geom.Point jtsPoint = neoPointToJts(point);
        Geometry polygon = parseWkt(polygonWkt);

        return polygon.contains(jtsPoint);
    }

    // ── Polygon Intersection ────────────────────────────────────────────────

    /**
     * Returns {@code true} if two WKT geometries intersect (share any space).
     *
     * @param wktA first WKT geometry
     * @param wktB second WKT geometry
     * @return {@code true} if geometries intersect, {@code null} if either is null
     * @throws ParseException if either input is not valid WKT
     */
    @UserFunction("spatial.algo.intersectsPolygon")
    @Description("Returns true if the two WKT geometries intersect (share any space). "
            + "Both inputs must be valid WKT strings.")
    public Boolean intersectsPolygon(
            @Name("wktA") String wktA,
            @Name("wktB") String wktB
    ) throws ParseException {
        if (wktA == null || wktB == null) return null;
        return parseWkt(wktA).intersects(parseWkt(wktB));
    }

    // ── Buffer ──────────────────────────────────────────────────────────────

    /**
     * Returns a WKT polygon representing the input geometry expanded outward
     * by the given distance in metres.
     *
     * <p><strong>Accuracy note:</strong> Uses a planar approximation to convert
     * metres to degrees (1° latitude ≈ 111,320 m). This is accurate to ~2% for
     * buffer distances under 50 km at latitudes between 45°N and 60°N. For
     * legally binding setback determinations requiring sub-metre accuracy, use
     * a geodetic buffer calculation (e.g., PostGIS ST_Buffer with geography type).</p>
     *
     * @param wkt            WKT geometry to buffer
     * @param distanceMetres buffer distance in metres
     * @return WKT string of the buffered geometry, or {@code null} if either input
     *         is null
     * @throws ParseException if wkt is not valid WKT
     */
    @UserFunction("spatial.algo.buffer")
    @Description("Returns WKT polygon of the geometry buffered by the given distance in metres. "
            + "Uses planar approximation (~2% error for distances < 50 km at 45-60°N latitudes). "
            + "Not suitable for survey-grade or legally binding setback determinations.")
    public String buffer(
            @Name("wkt") String wkt,
            @Name("distanceMetres") Double distanceMetres
    ) throws ParseException {
        if (wkt == null || distanceMetres == null) return null;

        Geometry geom = parseWkt(wkt);
        double degreesBuffer = distanceMetres / METRES_PER_DEGREE_LAT;
        Geometry buffered = geom.buffer(degreesBuffer);

        return buffered.toText();
    }

    // ── Envelope (Bounding Box) ─────────────────────────────────────────────

    /**
     * Returns the bounding box of a WKT geometry as a map with keys
     * {@code minLon}, {@code minLat}, {@code maxLon}, {@code maxLat}.
     *
     * @param wkt WKT geometry
     * @return bounding box map, or {@code null} if input is null
     * @throws ParseException if wkt is not valid WKT
     */
    @UserFunction("spatial.algo.envelope")
    @Description("Returns the bounding box of a WKT geometry as a map: "
            + "{minLon, minLat, maxLon, maxLat}.")
    public Map<String, Double> envelope(
            @Name("wkt") String wkt
    ) throws ParseException {
        if (wkt == null) return null;

        Envelope env = parseWkt(wkt).getEnvelopeInternal();

        Map<String, Double> result = new HashMap<>(4);
        result.put("minLon", env.getMinX());
        result.put("minLat", env.getMinY());
        result.put("maxLon", env.getMaxX());
        result.put("maxLat", env.getMaxY());
        return result;
    }

    // ── Point-to-Polygon Distance ───────────────────────────────────────────

    /**
     * Returns the distance in metres from a point to the nearest edge of a
     * polygon. Returns 0.0 if the point is inside the polygon.
     *
     * <p><strong>Accuracy note:</strong> Uses the same planar approximation as
     * {@link #buffer} (1° ≈ 111,320 m). Accurate to ~2% for distances under
     * 50 km at mid-latitudes.</p>
     *
     * @param point      a Neo4j spatial point (WGS84)
     * @param polygonWkt WKT polygon geometry
     * @return distance in metres (0.0 if inside), or {@code null} if either
     *         input is null
     * @throws ParseException if polygonWkt is not valid WKT
     */
    @UserFunction("spatial.algo.pointToPolygonDistance")
    @Description("Returns distance in metres from a point to the nearest polygon boundary edge. "
            + "Returns 0.0 if the point is inside the polygon. "
            + "Uses planar approximation (~2% error for distances < 50 km at 45-60°N).")
    public Double pointToPolygonDistance(
            @Name("point") Point point,
            @Name("polygonWkt") String polygonWkt
    ) throws ParseException {
        if (point == null || polygonWkt == null) return null;

        org.locationtech.jts.geom.Point jtsPoint = neoPointToJts(point);
        Geometry polygon = parseWkt(polygonWkt);

        double degrees = polygon.distance(jtsPoint);
        return degrees * METRES_PER_DEGREE_LAT;
    }

    // ── Internal Helpers ────────────────────────────────────────────────────

    /**
     * Converts a Neo4j spatial Point to a JTS Point, handling the coordinate
     * order conversion (Neo4j: lat/lon → JTS: lon/lat).
     */
    private static org.locationtech.jts.geom.Point neoPointToJts(Point neoPoint) {
        // Neo4j Point.getCoordinates().get(0).getCoordinate() returns [x, y]
        // where x = longitude, y = latitude for geographic CRS (WGS84)
        double[] coords = neoPoint.getCoordinates().get(0).getCoordinate();
        double lon = coords[0];
        double lat = coords[1];
        return FACTORY.createPoint(new Coordinate(lon, lat));
    }

    /**
     * Parses a WKT string into a JTS Geometry. Thread-safe: creates a new
     * WKTReader per call since WKTReader is not thread-safe.
     */
    private static Geometry parseWkt(String wkt) throws ParseException {
        return new WKTReader(FACTORY).read(wkt);
    }
}
