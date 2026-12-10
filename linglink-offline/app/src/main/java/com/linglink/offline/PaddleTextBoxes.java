package com.linglink.offline;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** DB quad postprocessing for the official PP-OCRv6 small detector, without OpenCV. */
final class PaddleTextBoxes {
    // det/inference.yml
    private static final float PIXEL_THRESHOLD = 0.2f;
    private static final double BOX_THRESHOLD = 0.45;
    private static final double UNCLIP_RATIO = 1.4;
    private static final int MAX_CANDIDATES = 3000;

    static List<Box> detect(FloatBuffer probability, int width, int height, int srcWidth, int srcHeight) {
        int size = width * height;
        if (probability.remaining() != size) throw new IllegalArgumentException("Invalid detection score map");
        byte[] mask = new byte[size];
        for (int i = 0; i < size; i++) {
            if (probability.get(i) > PIXEL_THRESHOLD) mask[i] = 1;
        }
        int[] queue = new int[size];
        int[] left = new int[height];
        int[] right = new int[height];
        long[] points = new long[height * 2];
        List<Box> found = new ArrayList<>();
        int candidates = 0;
        for (int seed = 0; seed < size && candidates < MAX_CANDIDATES; seed++) {
            if (mask[seed] == 0) continue;
            mask[seed] = 0;
            queue[0] = seed;
            int firstY = seed / width, lastY = firstY;
            left[firstY] = width;
            right[firstY] = -1;
            int end = 1;
            for (int i = 0; i < end; i++) {
                int y = queue[i] / width, x = queue[i] % width;
                while (y > lastY) {
                    left[++lastY] = width;
                    right[lastY] = -1;
                }
                left[y] = Math.min(left[y], x);
                right[y] = Math.max(right[y], x);
                for (int ny = Math.max(0, y - 1); ny <= Math.min(height - 1, y + 1); ny++) {
                    for (int nx = Math.max(0, x - 1); nx <= Math.min(width - 1, x + 1); nx++) {
                        int neighbor = ny * width + nx;
                        if (mask[neighbor] != 0) {
                            mask[neighbor] = 0;
                            queue[end++] = neighbor;
                        }
                    }
                }
            }
            if (end < 4 || lastY - firstY < 3) continue;
            candidates++;
            int count = 0;
            // Only row extrema can be on the component's convex hull.
            for (int y = firstY; y <= lastY; y++) {
                if (right[y] < 0) continue;
                points[count++] = point(left[y], y);
                if (right[y] != left[y]) points[count++] = point(right[y], y);
            }
            Rect rect = minimumRect(points, count);
            if (rect == null || Math.min(rect.width(), rect.height()) < 3
                    || rect.score(probability, width, height) < BOX_THRESHOLD) continue;

            // The orthogonal bounds of a round outset of a rectangle expand by this distance.
            double offset = UNCLIP_RATIO * rect.width() * rect.height()
                    / (2 * (rect.width() + rect.height()));
            if (Math.min(rect.width(), rect.height()) + 2 * offset < 5) continue;

            Box box = rect.outset(offset, (double) srcWidth / width, (double) srcHeight / height);
            if (box.width() >= 2 && box.height() >= 2) found.add(box);
        }
        return readingOrder(found);
    }

    private static List<Box> readingOrder(List<Box> boxes) {
        boxes.sort(Comparator.comparingDouble(Box::centerY));
        int start = 0;
        while (start < boxes.size()) {
            Box anchor = boxes.get(start);
            int end = start + 1;
            while (end < boxes.size()) {
                Box next = boxes.get(end);
                if (next.centerY() - anchor.centerY() > Math.min(anchor.height(), next.height()) * 0.55) {
                    break;
                }
                end++;
            }
            boxes.subList(start, end).sort(Comparator.comparingDouble(box -> box.x[0]));
            start = end;
        }
        return boxes;
    }

    private static long point(int x, int y) {
        return ((long) x << 32) | y;
    }

    private static int x(long p) {
        return (int) (p >>> 32);
    }

    private static int y(long p) {
        return (int) p;
    }

    private static long cross(long a, long b, long c) {
        return (long) (x(b) - x(a)) * (y(c) - y(a))
                - (long) (y(b) - y(a)) * (x(c) - x(a));
    }

    private static Rect minimumRect(long[] points, int count) {
        if (count < 3) return null;
        Arrays.sort(points, 0, count);
        long[] hull = new long[count * 2];
        int n = 0;
        for (int i = 0; i < count; i++) {
            while (n >= 2 && cross(hull[n - 2], hull[n - 1], points[i]) <= 0) n--;
            hull[n++] = points[i];
        }
        int lower = n;
        for (int i = count - 2; i >= 0; i--) {
            while (n > lower && cross(hull[n - 2], hull[n - 1], points[i]) <= 0) n--;
            hull[n++] = points[i];
        }
        n--; // The first point was repeated at the end.
        if (n < 3) return null;
        Rect best = null;
        double area = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            long a = hull[i], b = hull[(i + 1) % n];
            double dx = x(b) - x(a), dy = y(b) - y(a);
            if (Math.abs(dy) > Math.abs(dx)) {
                double oldX = dx;
                dx = dy;
                dy = -oldX;
            }
            double length = Math.copySign(Math.hypot(dx, dy), dx);
            double ux = dx / length, uy = dy / length;
            Rect candidate = new Rect(ux, uy);
            for (int p = 0; p < n; p++) {
                candidate.include(x(hull[p]), y(hull[p]));
            }
            double current = candidate.width() * candidate.height();
            if (current < area) {
                area = current;
                best = candidate;
            }
        }
        return best;
    }

    private static final class Rect {
        final double ux, uy;
        double minU = Double.POSITIVE_INFINITY, maxU = Double.NEGATIVE_INFINITY;
        double minV = Double.POSITIVE_INFINITY, maxV = Double.NEGATIVE_INFINITY;

        Rect(double ux, double uy) {
            this.ux = ux;
            this.uy = uy;
        }

        void include(double x, double y) {
            double u = x * ux + y * uy, v = -x * uy + y * ux;
            minU = Math.min(minU, u);
            maxU = Math.max(maxU, u);
            minV = Math.min(minV, v);
            maxV = Math.max(maxV, v);
        }

        double width() { return maxU - minU; }
        double height() { return maxV - minV; }

        double score(FloatBuffer probability, int width, int height) {
            Box quad = outset(0, 1, 1);
            int minX = Math.max(0, (int) Math.floor(min(quad.x)));
            int minY = Math.max(0, (int) Math.floor(min(quad.y)));
            int maxX = Math.min(width - 1, (int) Math.ceil(max(quad.x)));
            int maxY = Math.min(height - 1, (int) Math.ceil(max(quad.y)));
            int count = 0;
            double total = 0;
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    double u = x * ux + y * uy;
                    double v = -x * uy + y * ux;
                    if (u >= minU - 1e-5 && u <= maxU + 1e-5 && v >= minV - 1e-5 && v <= maxV + 1e-5) {
                        total += probability.get(y * width + x);
                        count++;
                    }
                }
            }
            return count == 0 ? 0 : total / count;
        }

        Box outset(double offset, double sx, double sy) {
            double l = minU - offset, r = maxU + offset, t = minV - offset, b = maxV + offset;
            return new Box(new double[]{(l * ux - t * uy) * sx, (r * ux - t * uy) * sx,
                    (r * ux - b * uy) * sx, (l * ux - b * uy) * sx},
                    new double[]{(l * uy + t * ux) * sy, (r * uy + t * ux) * sy,
                            (r * uy + b * ux) * sy, (l * uy + b * ux) * sy});
        }

        private static double min(double[] values) {
            return Math.min(Math.min(values[0], values[1]), Math.min(values[2], values[3]));
        }

        private static double max(double[] values) {
            return Math.max(Math.max(values[0], values[1]), Math.max(values[2], values[3]));
        }
    }

    static final class Box {
        final double[] x, y; // top-left, top-right, bottom-right, bottom-left

        Box(double[] x, double[] y) {
            this.x = x;
            this.y = y;
        }

        double width() { return Math.hypot(x[1] - x[0], y[1] - y[0]); }
        double height() { return Math.hypot(x[3] - x[0], y[3] - y[0]); }
        double centerY() { return (y[0] + y[2]) / 2; }
    }

    private PaddleTextBoxes() {}
}
