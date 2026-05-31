package me.hackware.client.systems.modules.categories.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import me.hackware.api.util.RenderUtils;

/**
 * Static helpers for emitting custom end-crystal wireframe shapes.
 * <p>
 * Each model is centred on {@code (cx, cy, cz)} (world space) and drawn via
 * {@link RenderUtils#emitLine} using the no-depth line batch (so the shape
 * is visible through walls).
 */
public final class CrystalModels {

    private CrystalModels() {}

    /* ─── Icosahedron (20-face, 12-vertex regular polyhedron) ─── */

    public static void renderIcosahedron(double cx, double cy, double cz,
                                          float scale, float yawDeg,
                                          int color, float lineWidth) {
        final float phi  = (1f + (float) Math.sqrt(5.0)) / 2f;
        final float norm = (float) Math.sqrt(1.0 + phi * phi);

        // 12 vertices of a regular icosahedron, normalised onto the unit sphere
        // and scaled to fit the vanilla crystal cube (~0.5 unit radius * scale).
        float[][] base = {
            { 0,  1,  phi}, { 0, -1,  phi}, { 0,  1, -phi}, { 0, -1, -phi},
            { 1,  phi, 0}, {-1,  phi, 0}, { 1, -phi, 0}, {-1, -phi, 0},
            { phi, 0,  1}, { phi, 0, -1}, {-phi, 0,  1}, {-phi, 0, -1}
        };

        float yaw  = (float) Math.toRadians(yawDeg);
        float cosY = (float) Math.cos(yaw);
        float sinY = (float) Math.sin(yaw);

        double[][] v = new double[12][3];
        for (int i = 0; i < 12; i++) {
            float x = base[i][0] / norm * scale;
            float y = base[i][1] / norm * scale;
            float z = base[i][2] / norm * scale;
            float rx = x * cosY - z * sinY;
            float rz = x * sinY + z * cosY;
            v[i][0] = cx + rx;
            v[i][1] = cy + y;
            v[i][2] = cz + rz;
        }

        // 30 edges of the icosahedron.
        int[][] edges = {
            {0,1},{0,4},{0,5},{0,8},{0,10},
            {1,6},{1,7},{1,8},{1,10},
            {2,3},{2,4},{2,5},{2,9},{2,11},
            {3,6},{3,7},{3,9},{3,11},
            {4,5},{4,8},{4,9},
            {5,10},{5,11},
            {6,7},{6,8},{6,9},
            {7,10},{7,11},
            {8,9},
            {10,11}
        };

        for (int[] e : edges) {
            RenderUtils.emitLine(
                v[e[0]][0], v[e[0]][1], v[e[0]][2],
                v[e[1]][0], v[e[1]][1], v[e[1]][2],
                color, lineWidth);
        }
    }

    /* ─── 24-cell — regular 4D polytope, Schlegel-projected with continuous 4D rotation ─── */

    /**
     * Render the regular 24-cell (24 octahedral cells, 24 vertices, 96 edges).
     * The polytope is rotated in the XW plane of 4D space by {@code spin4dDeg}
     * each frame, then projected to 3D via a perspective ("Schlegel") projection
     * with the 4D camera at distance {@code perspective} along W. The 3D result
     * is then yawed by {@code yaw3dDeg} for visibility, scaled, and translated
     * to the crystal centre. The 4D rotation makes cells continuously "unfold"
     * and "fold" as they pass through the projection plane.
     */
    public static void renderCell24(double cx, double cy, double cz,
                                     float scale,
                                     float spin4dDeg, float yaw3dDeg,
                                     float perspective,
                                     int color, float lineWidth) {
        final float spin4 = (float) Math.toRadians(spin4dDeg);
        final float cosA  = (float) Math.cos(spin4), sinA = (float) Math.sin(spin4);
        // Secondary 4D rotation in YW plane for a richer unfolding (different speed).
        final float spinB = spin4 * 0.37f;
        final float cosB  = (float) Math.cos(spinB), sinB = (float) Math.sin(spinB);

        final float yaw3  = (float) Math.toRadians(yaw3dDeg);
        final float cosY  = (float) Math.cos(yaw3), sinY = (float) Math.sin(yaw3);

        final float dist = Math.max(1.2f, perspective);

        // Project all 24 vertices once, reuse for each of the 96 edges.
        double[][] projected = new double[CELL24_VERTS.length][3];
        for (int i = 0; i < CELL24_VERTS.length; i++) {
            float[] v = CELL24_VERTS[i];
            float x = v[0], y = v[1], z = v[2], w = v[3];

            // Rotate in XW plane.
            float xr =  x * cosA + w * sinA;
            float wr = -x * sinA + w * cosA;
            // Rotate in YW plane.
            float yr =  y * cosB + wr * sinB;
            float wr2 = -y * sinB + wr * cosB;

            // Schlegel-style perspective projection 4D → 3D.
            float denom = dist - wr2;
            if (denom < 0.1f) denom = 0.1f; // avoid singularity / inversion
            float k = scale / denom;
            float px = xr * k;
            float py = yr * k;
            float pz = z  * k;

            // 3D yaw around Y for visibility.
            float yawedX =  px * cosY + pz * sinY;
            float yawedZ = -px * sinY + pz * cosY;

            projected[i][0] = cx + yawedX;
            projected[i][1] = cy + py;
            projected[i][2] = cz + yawedZ;
        }

        for (int[] e : CELL24_EDGES) {
            double[] a = projected[e[0]];
            double[] b = projected[e[1]];
            RenderUtils.emitLine(a[0], a[1], a[2], b[0], b[1], b[2], color, lineWidth);
        }
    }

    /** 24 vertices of the regular 24-cell — all permutations of (±1, ±1, 0, 0). */
    private static final float[][] CELL24_VERTS = buildCell24Verts();
    /** 96 edges — pairs of vertices at distance √2. */
    private static final int[][]   CELL24_EDGES = buildCell24Edges(CELL24_VERTS);

    private static float[][] buildCell24Verts() {
        List<float[]> verts = new ArrayList<>(24);
        // Choose 2 axes out of 4 to receive ±1; remaining 2 axes are 0.
        for (int i = 0; i < 4; i++) {
            for (int j = i + 1; j < 4; j++) {
                for (int si = -1; si <= 1; si += 2) {
                    for (int sj = -1; sj <= 1; sj += 2) {
                        float[] v = new float[4];
                        v[i] = si;
                        v[j] = sj;
                        verts.add(v);
                    }
                }
            }
        }
        return verts.toArray(new float[0][]);
    }

    private static int[][] buildCell24Edges(float[][] verts) {
        List<int[]> edges = new ArrayList<>(96);
        for (int a = 0; a < verts.length; a++) {
            for (int b = a + 1; b < verts.length; b++) {
                float dx = verts[a][0] - verts[b][0];
                float dy = verts[a][1] - verts[b][1];
                float dz = verts[a][2] - verts[b][2];
                float dw = verts[a][3] - verts[b][3];
                float d2 = dx * dx + dy * dy + dz * dz + dw * dw;
                // Edge length on the 24-cell is √2, so squared distance is 2.
                if (Math.abs(d2 - 2f) < 1e-4f) {
                    edges.add(new int[]{a, b});
                }
            }
        }
        return edges.toArray(new int[0][]);
    }

    /* ─── d100 / Zocchihedron — Goldberg-polyhedron sphere (12 pentagons + 30 hexagons, 42 faces) ─── */

    /**
     * Render the Goldberg d100 sphere. Rotation is applied as a yaw of
     * {@code spinDeg} around the world Y axis, then a tilt of
     * {@code tiltDeg} forward (rotation around the world X axis) so the
     * spin axis appears tilted from vertical.
     */
    public static void renderHectohedron(double cx, double cy, double cz,
                                          float scale,
                                          float spinDeg, float tiltDeg,
                                          int color, float lineWidth,
                                          boolean fill, int fillColor) {
        final float radius = scale * 1.05f;
        final float spin = (float) Math.toRadians(spinDeg);
        final float tilt = (float) Math.toRadians(tiltDeg);
        final float cosS = (float) Math.cos(spin), sinS = (float) Math.sin(spin);
        final float cosT = (float) Math.cos(tilt), sinT = (float) Math.sin(tilt);

        // Optional filled faces — emit first so wireframe sits on top.
        if (fill && (fillColor >>> 24) != 0) {
            for (float[][] face : HECTO_FACES) {
                int n = face.length;
                if (n < 3) continue;
                double[] tx = new double[n], ty = new double[n], tz = new double[n];
                for (int i = 0; i < n; i++) {
                    transformHecto(face[i], radius, cosS, sinS, cosT, sinT, cx, cy, cz, tx, ty, tz, i);
                }
                // Fan triangulation rooted at vertex 0 via emitFillQuad
                // (quad renders as [0,1,2]+[0,2,3]).
                for (int i = 1; i + 2 <= n - 1; i += 2) {
                    int a = 0, b = i, c = i + 1, d = i + 2;
                    RenderUtils.emitFillQuad(
                        tx[a], ty[a], tz[a],
                        tx[b], ty[b], tz[b],
                        tx[c], ty[c], tz[c],
                        tx[d], ty[d], tz[d],
                        fillColor);
                }
                // If the last triangle wasn't covered by a quad pair, emit it as a
                // degenerate quad to fill the polygon completely.
                if ((n - 1) % 2 == 1) {
                    int a = 0, c = n - 2, d = n - 1;
                    RenderUtils.emitFillQuad(
                        tx[a], ty[a], tz[a],
                        tx[c], ty[c], tz[c],
                        tx[d], ty[d], tz[d],
                        tx[a], ty[a], tz[a],
                        fillColor);
                }
            }
        }

        // Wireframe edges.
        for (float[] e : HECTO_EDGES) {
            double[] p1 = transformHectoEndpoint(e, 0, radius, cosS, sinS, cosT, sinT, cx, cy, cz);
            double[] p2 = transformHectoEndpoint(e, 3, radius, cosS, sinS, cosT, sinT, cx, cy, cz);
            RenderUtils.emitLine(p1[0], p1[1], p1[2], p2[0], p2[1], p2[2], color, lineWidth);
        }
    }

    /** Apply spin-then-tilt rotation + radius scale + world translation to a unit-sphere point. */
    private static double[] transformHectoEndpoint(float[] src, int offset, float radius,
                                                     float cosS, float sinS, float cosT, float sinT,
                                                     double cx, double cy, double cz) {
        float x = src[offset]     * radius;
        float y = src[offset + 1] * radius;
        float z = src[offset + 2] * radius;
        // Yaw around Y.
        float yx =  x * cosS + z * sinS;
        float yz = -x * sinS + z * cosS;
        // Tilt around X.
        float ty = y * cosT - yz * sinT;
        float tz = y * sinT + yz * cosT;
        return new double[]{cx + yx, cy + ty, cz + tz};
    }

    private static void transformHecto(float[] v, float radius,
                                        float cosS, float sinS, float cosT, float sinT,
                                        double cx, double cy, double cz,
                                        double[] outX, double[] outY, double[] outZ, int idx) {
        double[] p = transformHectoEndpoint(v, 0, radius, cosS, sinS, cosT, sinT, cx, cy, cz);
        outX[idx] = p[0]; outY[idx] = p[1]; outZ[idx] = p[2];
    }

    /** Precomputed Goldberg-polyhedron edges on the unit sphere ([ax,ay,az,bx,by,bz]). */
    private static final float[][] HECTO_EDGES;
    /** Precomputed Goldberg-polyhedron faces on the unit sphere (each [n][3]). */
    private static final float[][][] HECTO_FACES;
    static {
        Object[] built = buildHecto();
        HECTO_EDGES = (float[][])    built[0];
        HECTO_FACES = (float[][][]) built[1];
    }

    private static Object[] buildHecto() {
        // ── Icosahedron base (12 verts, 20 triangles) ──
        final float X = 0.525731112119133606f;
        final float Z = 0.850651076269151229f;
        float[][] iv = {
            {-X, 0f,  Z}, { X, 0f,  Z}, {-X, 0f, -Z}, { X, 0f, -Z},
            {0f,  Z,  X}, {0f,  Z, -X}, {0f, -Z,  X}, {0f, -Z, -X},
            { Z,  X, 0f}, {-Z,  X, 0f}, { Z, -X, 0f}, {-Z, -X, 0f}
        };
        int[][] iff = {
            {0,4,1},{0,9,4},{9,5,4},{4,5,8},{4,8,1},
            {8,10,1},{8,3,10},{5,3,8},{5,2,3},{2,7,3},
            {7,10,3},{7,6,10},{7,11,6},{11,0,6},{0,1,6},
            {6,1,10},{9,0,11},{9,11,2},{9,2,5},{7,2,11}
        };

        final int N = 2; // subdivisions per icosa face → Goldberg G(2,0): 12 pent + 30 hex = 42 faces
        Map<Long, Integer> vertDedupe = new HashMap<>();
        List<float[]> verts = new ArrayList<>();
        List<int[]>   tris  = new ArrayList<>();

        // Subdivide each icosahedron triangle into N² sub-triangles, project to sphere.
        for (int[] face : iff) {
            float[] a = iv[face[0]], b = iv[face[1]], c = iv[face[2]];
            int[][] grid = new int[N + 1][N + 1];
            for (int i = 0; i <= N; i++) {
                for (int j = 0; j <= N - i; j++) {
                    int k = N - i - j;
                    float vx = (i * a[0] + j * b[0] + k * c[0]) / N;
                    float vy = (i * a[1] + j * b[1] + k * c[1]) / N;
                    float vz = (i * a[2] + j * b[2] + k * c[2]) / N;
                    float len = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
                    vx /= len; vy /= len; vz /= len;
                    long key = coordKey(vx, vy, vz);
                    Integer idx = vertDedupe.get(key);
                    if (idx == null) {
                        idx = verts.size();
                        verts.add(new float[]{vx, vy, vz});
                        vertDedupe.put(key, idx);
                    }
                    grid[i][j] = idx;
                }
            }
            for (int i = 0; i < N; i++) {
                for (int j = 0; j < N - i; j++) {
                    tris.add(new int[]{grid[i][j], grid[i + 1][j], grid[i][j + 1]});
                    if (i + j < N - 1) {
                        tris.add(new int[]{grid[i + 1][j], grid[i + 1][j + 1], grid[i][j + 1]});
                    }
                }
            }
        }

        // Centroid of each triangle (projected to sphere) — these become the dual vertices.
        float[][] centroids = new float[tris.size()][3];
        for (int t = 0; t < tris.size(); t++) {
            int[] tri = tris.get(t);
            float[] v0 = verts.get(tri[0]);
            float[] v1 = verts.get(tri[1]);
            float[] v2 = verts.get(tri[2]);
            float vx = (v0[0] + v1[0] + v2[0]) / 3f;
            float vy = (v0[1] + v1[1] + v2[1]) / 3f;
            float vz = (v0[2] + v1[2] + v2[2]) / 3f;
            float len = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
            centroids[t][0] = vx / len;
            centroids[t][1] = vy / len;
            centroids[t][2] = vz / len;
        }

        // Each interior edge of the geodesic triangulation is shared by exactly two
        // triangles. Connecting those two centroids gives an edge of the dual
        // (Goldberg) polyhedron — i.e. a hex/pent face edge.
        Map<Long, Integer> edgeMap = new HashMap<>();
        List<float[]> edges = new ArrayList<>();
        for (int t = 0; t < tris.size(); t++) {
            int[] tri = tris.get(t);
            int[][] triEdges = {{tri[0], tri[1]}, {tri[1], tri[2]}, {tri[2], tri[0]}};
            for (int[] e : triEdges) {
                int lo = Math.min(e[0], e[1]);
                int hi = Math.max(e[0], e[1]);
                long key = ((long) lo << 32) | (hi & 0xFFFFFFFFL);
                Integer other = edgeMap.get(key);
                if (other == null) {
                    edgeMap.put(key, t);
                } else {
                    float[] c1 = centroids[other];
                    float[] c2 = centroids[t];
                    edges.add(new float[]{c1[0], c1[1], c1[2], c2[0], c2[1], c2[2]});
                }
            }
        }

        // ── Build dual faces: one polygon per geodesic vertex ──
        // Collect all triangle indices touching each vertex.
        Map<Integer, List<Integer>> vertToTris = new HashMap<>();
        for (int t = 0; t < tris.size(); t++) {
            int[] tri = tris.get(t);
            for (int vi : tri) {
                vertToTris.computeIfAbsent(vi, k -> new ArrayList<>()).add(t);
            }
        }
        List<float[][]> faces = new ArrayList<>();
        for (Map.Entry<Integer, List<Integer>> entry : vertToTris.entrySet()) {
            int vi = entry.getKey();
            List<Integer> incident = entry.getValue();
            if (incident.size() < 3) continue;
            float[] v = verts.get(vi); // the vertex (already on unit sphere)

            // Build a tangent basis (u, w) perpendicular to v.
            float ux, uy, uz;
            if (Math.abs(v[1]) < 0.99f) { ux =  v[2]; uy = 0f;   uz = -v[0]; }
            else                          { ux = 0f;  uy = -v[2]; uz =  v[1]; }
            float ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
            ux /= ul; uy /= ul; uz /= ul;
            float wx = v[1] * uz - v[2] * uy;
            float wy = v[2] * ux - v[0] * uz;
            float wz = v[0] * uy - v[1] * ux;

            // Sort incident centroids by angle in the tangent plane.
            Integer[] order = incident.toArray(new Integer[0]);
            float[] angles = new float[order.length];
            for (int i = 0; i < order.length; i++) {
                float[] c = centroids[order[i]];
                float du = (c[0] - v[0]) * ux + (c[1] - v[1]) * uy + (c[2] - v[2]) * uz;
                float dw = (c[0] - v[0]) * wx + (c[1] - v[1]) * wy + (c[2] - v[2]) * wz;
                angles[i] = (float) Math.atan2(dw, du);
            }
            // Selection sort by angle (small N: 5 or 6).
            for (int i = 0; i < order.length - 1; i++) {
                int min = i;
                for (int j = i + 1; j < order.length; j++) {
                    if (angles[j] < angles[min]) min = j;
                }
                if (min != i) {
                    float ta = angles[i]; angles[i] = angles[min]; angles[min] = ta;
                    Integer to = order[i]; order[i] = order[min]; order[min] = to;
                }
            }
            float[][] face = new float[order.length][3];
            for (int i = 0; i < order.length; i++) {
                face[i] = centroids[order[i]];
            }
            faces.add(face);
        }
        return new Object[]{ edges.toArray(new float[0][]), faces.toArray(new float[0][][]) };
    }

    private static long coordKey(float x, float y, float z) {
        // Bijective pack of three rounded coords (no XOR hash → zero collision).
        // x/y/z are on the unit sphere → ±1, so * 100000 fits comfortably in 21 bits
        // after a +200000 bias.
        long ix = (Math.round(x * 100000f) + 200000L) & 0x1FFFFFL; // 21 bits
        long iy = (Math.round(y * 100000f) + 200000L) & 0x1FFFFFL;
        long iz = (Math.round(z * 100000f) + 200000L) & 0x1FFFFFL;
        return (ix << 42) | (iy << 21) | iz;
    }

    /**
     * Emit orbital rings around the crystal centre — each ring sits on a
     * distinct axis (X, Y, Z, then diagonals). Each ring's axis is then
     * <em>tumbled</em> (precessed) around a perpendicular axis by
     * {@code ringSpinDeg} so the ring visibly orbits over time. (A flat
     * 50-gon spinning around its own normal is rotationally symmetric and
     * therefore invisible — precession is what reads as motion.)
     */
    public static void renderHectohedronRings(double cx, double cy, double cz,
                                                float scale, int color, float lineWidth,
                                                int ringCount, float ringRadiusMul,
                                                float ringSpinDeg) {
        if (ringCount <= 0) return;
        float radius = scale * Math.max(0.1f, ringRadiusMul);
        float spin   = (float) Math.toRadians(ringSpinDeg);
        int n = Math.min(ringCount, RING_AXES.length);
        for (int r = 0; r < n; r++) {
            float[] axis = RING_AXES[r];
            // Pick a tumble axis perpendicular to the ring's own axis.
            // Use world Y unless the ring axis is itself near Y, in which case use X.
            float tx, ty, tz;
            if (Math.abs(axis[1]) < 0.9f) { tx = 0f; ty = 1f; tz = 0f; }
            else                            { tx = 1f; ty = 0f; tz = 0f; }
            // Stagger phase per ring so they don't all peak at once.
            float phase = spin + r * 0.6f;
            float[] tumbled = rotateAroundAxis(axis[0], axis[1], axis[2],
                                                 tx, ty, tz, phase);
            renderRingAroundAxis(cx, cy, cz, radius, tumbled[0], tumbled[1], tumbled[2],
                                  0f, color, lineWidth);
        }
    }

    /** Rodrigues rotation of a vector around a unit axis by {@code angleRad}. */
    private static float[] rotateAroundAxis(float vx, float vy, float vz,
                                              float ax, float ay, float az,
                                              float angleRad) {
        float c = (float) Math.cos(angleRad);
        float s = (float) Math.sin(angleRad);
        float dot = ax * vx + ay * vy + az * vz;
        // k × v
        float kxvx = ay * vz - az * vy;
        float kxvy = az * vx - ax * vz;
        float kxvz = ax * vy - ay * vx;
        float rx = vx * c + kxvx * s + ax * dot * (1f - c);
        float ry = vy * c + kxvy * s + ay * dot * (1f - c);
        float rz = vz * c + kxvz * s + az * dot * (1f - c);
        // Renormalise to keep it on the unit sphere.
        float len = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        return new float[]{rx / len, ry / len, rz / len};
    }

    /** Cardinal + diagonal axes (already unit-length) for ring orientation. */
    private static final float[][] RING_AXES;
    static {
        float s = (float) (1.0 / Math.sqrt(2.0));
        RING_AXES = new float[][]{
            {0f, 1f, 0f},   // Y
            {1f, 0f, 0f},   // X
            {0f, 0f, 1f},   // Z
            { s, 0f,  s},
            { s, 0f, -s},
            {0f,  s,  s},
            {0f,  s, -s},
            { s,  s, 0f}
        };
    }

    /**
     * Emit a flat 50-gon ring of radius {@code radius} whose plane is normal
     * to {@code (nx, ny, nz)} (must be unit-length). The ring is rotated
     * within its own plane by {@code spinRad}.
     */
    private static void renderRingAroundAxis(double cx, double cy, double cz, float radius,
                                              float nx, float ny, float nz,
                                              float spinRad,
                                              int color, float lineWidth) {
        final int sides = 50;
        // Build an orthonormal basis (u, v) for the plane perpendicular to n.
        float ux, uy, uz;
        if (Math.abs(ny) < 0.99f) {
            // u = n × Y
            ux =  nz; uy = 0f; uz = -nx;
        } else {
            // n is near Y — fall back to n × X
            ux = 0f;  uy = -nz; uz = ny;
        }
        float ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= ul; uy /= ul; uz /= ul;
        // v = n × u
        float vx = ny * uz - nz * uy;
        float vy = nz * ux - nx * uz;
        float vz = nx * uy - ny * ux;

        // Apply spin (rotate the in-plane basis by spinRad).
        float cs = (float) Math.cos(spinRad);
        float sn = (float) Math.sin(spinRad);
        float u2x = ux * cs + vx * sn, u2y = uy * cs + vy * sn, u2z = uz * cs + vz * sn;
        float v2x = -ux * sn + vx * cs, v2y = -uy * sn + vy * cs, v2z = -uz * sn + vz * cs;

        double[][] v = new double[sides][3];
        for (int i = 0; i < sides; i++) {
            float a = (float) (i * 2.0 * Math.PI / sides);
            float ca = (float) Math.cos(a) * radius;
            float sa = (float) Math.sin(a) * radius;
            v[i][0] = cx + ca * u2x + sa * v2x;
            v[i][1] = cy + ca * u2y + sa * v2y;
            v[i][2] = cz + ca * u2z + sa * v2z;
        }

        for (int i = 0; i < sides; i++) {
            int j = (i + 1) % sides;
            RenderUtils.emitLine(
                v[i][0], v[i][1], v[i][2],
                v[j][0], v[j][1], v[j][2],
                color, lineWidth);
        }
    }

    /* ─── Pentagonal bipyramid (decahedron) with orbiting rings ─── */

    public static void renderRingedDecahedron(double cx, double cy, double cz,
                                                float scale, float yawDeg,
                                                int color, float lineWidth,
                                                int ringCount, float ringRadiusMul,
                                                float ringSpinDeg) {
        float radius     = scale;
        float halfHeight = scale * 1.1f;

        float yaw  = (float) Math.toRadians(yawDeg);
        float cosY = (float) Math.cos(yaw);
        float sinY = (float) Math.sin(yaw);

        // Pentagon ring at the equator.
        double[][] pent = new double[5][3];
        for (int i = 0; i < 5; i++) {
            float a = (float) (i * 2.0 * Math.PI / 5.0);
            float x = (float) Math.cos(a) * radius;
            float z = (float) Math.sin(a) * radius;
            float rx = x * cosY - z * sinY;
            float rz = x * sinY + z * cosY;
            pent[i][0] = cx + rx;
            pent[i][1] = cy;
            pent[i][2] = cz + rz;
        }

        double topX = cx, topY = cy + halfHeight, topZ = cz;
        double botX = cx, botY = cy - halfHeight, botZ = cz;

        for (int i = 0; i < 5; i++) {
            int j = (i + 1) % 5;
            // pentagon edges
            RenderUtils.emitLine(
                pent[i][0], pent[i][1], pent[i][2],
                pent[j][0], pent[j][1], pent[j][2],
                color, lineWidth);
            // top apex spokes
            RenderUtils.emitLine(
                pent[i][0], pent[i][1], pent[i][2],
                topX, topY, topZ,
                color, lineWidth);
            // bottom apex spokes
            RenderUtils.emitLine(
                pent[i][0], pent[i][1], pent[i][2],
                botX, botY, botZ,
                color, lineWidth);
        }

        // Vanilla-style frame rings — square loops centred on the crystal,
        // each tilted at a fixed orientation and all spinning around the
        // crystal's Y axis at {@code ringSpinDeg}.
        float ringRadius = scale * Math.max(0.1f, ringRadiusMul);
        float globalSpin = (float) Math.toRadians(ringSpinDeg);
        for (int r = 0; r < ringCount; r++) {
            // Tilt each frame at a different fixed axis (45°, 135°, ...) so they
            // overlap like the vanilla end crystal's two frame parts.
            float tiltDeg = 45f + r * (180f / Math.max(1, ringCount));
            float tilt = (float) Math.toRadians(tiltDeg);
            renderSquareFrame(cx, cy, cz, ringRadius, globalSpin, tilt, color, lineWidth);
        }
    }

    /**
     * Emit a square frame outline anchored at {@code (cx,cy,cz)}, tilted by
     * {@code tiltRad} around the local X axis and then spun by {@code yawRad}
     * around the world Y axis — mimics the vanilla end crystal's ring frames.
     */
    private static void renderSquareFrame(double cx, double cy, double cz, float halfSize,
                                            float yawRad, float tiltRad,
                                            int color, float lineWidth) {
        float cosY = (float) Math.cos(yawRad);
        float sinY = (float) Math.sin(yawRad);
        float cosT = (float) Math.cos(tiltRad);
        float sinT = (float) Math.sin(tiltRad);

        // 4 corners of a square on the XZ plane.
        float[][] base = {
            { -halfSize, 0,  halfSize},
            {  halfSize, 0,  halfSize},
            {  halfSize, 0, -halfSize},
            { -halfSize, 0, -halfSize}
        };

        double[][] v = new double[4][3];
        for (int i = 0; i < 4; i++) {
            float x = base[i][0];
            float z = base[i][2];
            // Tilt around X: y = -z*sin(t), z' = z*cos(t).
            float ty = -z * sinT;
            float tz =  z * cosT;
            // Yaw around Y.
            float rx = x * cosY - tz * sinY;
            float rz = x * sinY + tz * cosY;
            v[i][0] = cx + rx;
            v[i][1] = cy + ty;
            v[i][2] = cz + rz;
        }

        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            RenderUtils.emitLine(
                v[i][0], v[i][1], v[i][2],
                v[j][0], v[j][1], v[j][2],
                color, lineWidth);
        }
    }
}
