package com.evo.mapper;
import java.util.*;

/** Finds round on-screen controls (gradient Hough transform) and guesses their role by position. */
public final class Detector {
    public static List<float[]> find(int[] px, int w, int h) {
        float[] g = new float[w * h];
        for (int i = 0; i < g.length; i++)
            g[i] = ((px[i] >> 16 & 255) * 3 + (px[i] >> 8 & 255) * 6 + (px[i] & 255)) / 10f;
        int rMin = Math.max(6, h * 4 / 100), rMax = h * 18 / 100;
        int[] acc = new int[w * h];
        List<float[]> edges = new ArrayList<>();
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            float gx = g[i-w+1] + 2*g[i+1] + g[i+w+1] - g[i-w-1] - 2*g[i-1] - g[i+w-1];
            float gy = g[i+w-1] + 2*g[i+w] + g[i+w+1] - g[i-w-1] - 2*g[i-w] - g[i-w+1];
            float m = (float) Math.hypot(gx, gy);
            if (m < 80) continue;
            float ux = gx / m, uy = gy / m;
            edges.add(new float[]{x, y, ux, uy});
            for (int s = -1; s <= 1; s += 2) for (int r = rMin; r <= rMax; r++) {
                int cx = Math.round(x + s * r * ux), cy = Math.round(y + s * r * uy);
                if (cx >= 0 && cy >= 0 && cx < w && cy < h) acc[cy * w + cx]++;
            }
        }
        List<int[]> peaks = new ArrayList<>();
        for (int y = 2; y < h - 2; y++) for (int x = 2; x < w - 2; x++) {
            if (!(x < w * 0.4f && y > h * 0.4f || x > w * 0.55f && y > h * 0.3f)) continue;
            int sum = 0;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) sum += acc[(y+dy) * w + x + dx];
            if (sum > rMin * 3) peaks.add(new int[]{x, y, sum});
        }
        peaks.sort((a, b) -> b[2] - a[2]);
        List<float[]> out = new ArrayList<>();
        List<int[]> tried = new ArrayList<>();
        for (int[] p : peaks) {
            if (tried.size() >= 200 || out.size() >= 12) break;
            boolean near = false;
            for (int[] t : tried) near |= Math.hypot(p[0]-t[0], p[1]-t[1]) < rMin;
            for (float[] c : out) near |= Math.hypot(p[0]-c[0], p[1]-c[1]) < c[2] + rMin;
            if (near) continue;
            tried.add(p);
            int[] hist = new int[rMax + 3];
            for (float[] e : edges) {
                float dx = e[0] - p[0], dy = e[1] - p[1];
                float d = (float) Math.sqrt(dx*dx + dy*dy);
                if (d < rMin || d > rMax || Math.abs(dx * e[2] + dy * e[3]) < 0.95f * d) continue;
                hist[Math.round(d)]++;
            }
            int best = 0; float score = 0;
            for (int r = rMin; r <= rMax; r++) {
                float s = (float) ((hist[r-1] + hist[r] + hist[r+1]) / (2 * Math.PI * r));
                if (s > score) { score = s; best = r; }
            }
            if (score >= 0.6f) out.add(new float[]{p[0], p[1], best});
        }
        return out;
    }

    /** 16x16 brightness-independent picture of the icon inside a button; null if it is flat. */
    public static float[] signature(int[] px, int w, int h, float cx, float cy, float r) {
        float[] s = new float[256]; float mean = 0, norm = 0;
        for (int i = 0; i < 256; i++) {
            int x = Math.max(0, Math.min(w - 1, Math.round(cx + ((i % 16) - 7.5f) / 7.5f * r * 0.7f)));
            int y = Math.max(0, Math.min(h - 1, Math.round(cy + ((i / 16) - 7.5f) / 7.5f * r * 0.7f)));
            int p = px[y * w + x];
            s[i] = ((p >> 16 & 255) + (p >> 8 & 255) + (p & 255)) / 3f; mean += s[i] / 256;
        }
        for (int i = 0; i < 256; i++) { s[i] -= mean; norm += s[i] * s[i]; }
        if (norm < 256 * 100) return null;
        for (int i = 0; i < 256; i++) s[i] /= (float) Math.sqrt(norm);
        return s;
    }

    static float match(int[] px, int w, int h, float[] c, float[] t) {
        float best = 0;
        for (int dx = -3; dx <= 3; dx++) for (int dy = -3; dy <= 3; dy++) for (int k = -1; k <= 2; k++) {
            float[] s = signature(px, w, h, c[0] + dx, c[1] + dy, c[2] * (1 + k * 0.1f));
            if (s == null) continue;
            float dot = 0;
            for (int i = 0; i < 256; i++) dot += s[i] * t[i];
            best = Math.max(best, dot);
        }
        return best;
    }

    /** Learned icons win; the rest are guessed by position. */
    public static Map<String, float[]> recognize(int[] px, int w, int h, List<float[]> found, Map<String, float[]> icons) {
        Map<String, float[]> m = new LinkedHashMap<>();
        List<float[]> rest = new ArrayList<>(found);
        while (true) {
            float best = 0.75f; String name = null; float[] hit = null;
            for (Map.Entry<String, float[]> e : icons.entrySet()) {
                if (m.containsKey(e.getKey())) continue;
                for (float[] c : rest) {
                    float s = match(px, w, h, c, e.getValue());
                    if (s > best) { best = s; name = e.getKey(); hit = c; }
                }
            }
            if (hit == null) break;
            m.put(name, hit); rest.remove(hit);
        }
        assign(rest, w, h).forEach(m::putIfAbsent);
        return m;
    }

    public static Map<String, float[]> assign(List<float[]> found, int w, int h) {
        Map<String, float[]> m = new LinkedHashMap<>();
        List<float[]> right = new ArrayList<>();
        for (float[] c : found) {
            if (c[0] > w / 2f) right.add(c);
            else if (!m.containsKey("LS") || c[2] > m.get("LS")[2]) m.put("LS", c);
        }
        right.sort((a, b) -> Float.compare(b[2], a[2]));
        if (!right.isEmpty()) m.put("RT", right.remove(0));            // biggest: attack
        if (right.size() > 1) {                                        // highest: aim
            float[] top = Collections.min(right, (a, b) -> Float.compare(a[1], b[1]));
            right.remove(top); m.put("LT", top);
        }
        right.sort((a, b) -> Double.compare(Math.hypot(w-a[0], h-a[1]), Math.hypot(w-b[0], h-b[1])));
        String[] names = {"A", "X", "B", "Y", "RB", "LB"};
        for (int i = 0; i < right.size() && i < names.length; i++) m.put(names[i], right.get(i));
        return m;
    }
}
