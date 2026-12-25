package me.cookie.cookieGlib.svg.shape;

import me.cookie.cookieGlib.svg.SvgNumbers;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;

public final class SvgPath {

    private static final int CUBIC = 1;
    private static final int QUADRATIC = 2;
    private static final double QUARTER_TURN = Math.PI / 2.0;
    // 单条路径最大段数与测长展平步数上限，防止超长路径数据拖慢解析线程。
    private static final int MAX_SEGMENTS = 16384;
    private static final int MAX_LENGTH_STEPS = 100000;

    private SvgPath() {
    }

    public static double lengthScale(Shape path, String raw) {
        if (path == null || raw == null) return 1;
        double[] author = SvgNumbers.list(raw);
        if (author.length != 1 || author[0] <= 0) return 1;
        double length = 0, x = 0, y = 0, startX = 0, startY = 0;
        double[] point = new double[6];
        var bounds = path.getBounds2D();
        double span = Math.max(bounds.getWidth(), bounds.getHeight());
        double flatness = Double.isFinite(span) ? Math.max(.1, span / 10000.0) : .1;
        int steps = 0;
        for (PathIterator it = path.getPathIterator(null, flatness); !it.isDone(); it.next()) {
            if (++steps > MAX_LENGTH_STEPS) return 1;
            int type = it.currentSegment(point);
            if (type == PathIterator.SEG_MOVETO) {
                startX = point[0];
                startY = point[1];
            } else {
                if (type == PathIterator.SEG_CLOSE) {
                    point[0] = startX;
                    point[1] = startY;
                }
                length += Math.hypot(point[0] - x, point[1] - y);
            }
            x = point[0];
            y = point[1];
        }
        double scale = length / author[0];
        return scale > 0 && scale <= Float.MAX_VALUE ? scale : 1;
    }

    /** SVG 圆角矩形从上边左端顺时针描边，Java2D 的 RoundRectangle2D 从左边向下。 */
    public static Path2D.Double roundedRect(double x, double y, double w, double h, double rx, double ry) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(x + rx, y);
        double right = x + w - 2 * rx, bottom = y + h - 2 * ry;
        path.append(new Arc2D.Double(right, y, 2 * rx, 2 * ry, 90, -90, Arc2D.OPEN), true);
        path.append(new Arc2D.Double(right, bottom, 2 * rx, 2 * ry, 0, -90, Arc2D.OPEN), true);
        path.append(new Arc2D.Double(x, bottom, 2 * rx, 2 * ry, -90, -90, Arc2D.OPEN), true);
        path.append(new Arc2D.Double(x, y, 2 * rx, 2 * ry, 180, -90, Arc2D.OPEN), true);
        path.closePath();
        return path;
    }

    public record Parsed(Path2D.Double path, int segments) {
    }

    public static Path2D.Double points(String raw, boolean closed) {
        return pointsDetailed(raw, closed).path();
    }

    public static Parsed pointsDetailed(String raw, boolean closed) {
        Path2D.Double path = new Path2D.Double();
        if (raw == null) return new Parsed(path, 0);
        SvgNumbers input = new SvgNumbers(raw);
        int segments = 0;
        while (!input.end() && segments < MAX_SEGMENTS) {
            double x = input.number();
            input.separator();
            double y = input.number();
            if (Double.isNaN(x) || Double.isNaN(y)) break;
            if (path.getCurrentPoint() == null) path.moveTo(x, y);
            else path.lineTo(x, y);
            segments++;
            input.separator();
        }
        if (closed && path.getCurrentPoint() != null) path.closePath();
        return new Parsed(path, segments);
    }

    public static Path2D.Double parse(String d) {
        return parseDetailed(d).path();
    }

    public static Parsed parseDetailed(String d) {
        Path2D.Double path = new Path2D.Double();
        if (d == null || d.isBlank()) {
            return new Parsed(path, 0);
        }
        Parser parser = new Parser(d, path);
        parser.run();
        return new Parsed(path, parser.segments);
    }

    private static final class Parser {

        private final SvgNumbers input;
        private final Path2D.Double path;
        private final double[] values = new double[6];
        private double currentX;
        private double currentY;
        private double startX;
        private double startY;
        private double controlX;
        private double controlY;
        private int controlKind;
        private char command;
        private int segments;

        Parser(String text, Path2D.Double path) {
            this.input = new SvgNumbers(text);
            this.path = path;
        }

        void run() {
            if (input.peek() != 'M' && input.peek() != 'm') return;
            while (!input.end()) {
                char ch = input.peek();
                if (isCommand(ch)) {
                    input.take(ch);
                    input.spaces();
                    if (ch == 'Z' || ch == 'z') {
                        close();
                        continue;
                    }
                    command = ch;
                }
                // 仅输出完整的路径段，遇到无效输入或达到段数上限时保留此前解析成功的部分。
                if (command == 0 || segments >= MAX_SEGMENTS || !apply(command)) return;
                segments++;
                if (command == 'M') command = 'L';
                else if (command == 'm') command = 'l';
            }
        }

        private boolean apply(char cmd) {
            return switch (cmd) {
                case 'M' -> move(false);
                case 'm' -> move(true);
                case 'L' -> line(false);
                case 'l' -> line(true);
                case 'H' -> horizontal(false);
                case 'h' -> horizontal(true);
                case 'V' -> vertical(false);
                case 'v' -> vertical(true);
                case 'C' -> cubic(false, false);
                case 'c' -> cubic(true, false);
                case 'S' -> cubic(false, true);
                case 's' -> cubic(true, true);
                case 'Q' -> quadratic(false, false);
                case 'q' -> quadratic(true, false);
                case 'T' -> quadratic(false, true);
                case 't' -> quadratic(true, true);
                case 'A' -> arc(false);
                case 'a' -> arc(true);
                default -> false;
            };
        }

        private void close() {
            path.closePath();
            currentX = startX;
            currentY = startY;
            controlKind = 0;
            command = 0;
        }

        private boolean move(boolean relative) {
            if (!readArguments(2)) {
                return false;
            }
            double x = relative ? values[0] + currentX : values[0];
            double y = relative ? values[1] + currentY : values[1];
            path.moveTo(x, y);
            currentX = x;
            currentY = y;
            startX = x;
            startY = y;
            controlKind = 0;
            return true;
        }

        private boolean line(boolean relative) {
            if (!readArguments(2)) {
                return false;
            }
            double x = relative ? values[0] + currentX : values[0];
            double y = relative ? values[1] + currentY : values[1];
            path.lineTo(x, y);
            currentX = x;
            currentY = y;
            controlKind = 0;
            return true;
        }

        private boolean horizontal(boolean relative) {
            if (!readArguments(1)) {
                return false;
            }
            double x = relative ? values[0] + currentX : values[0];
            path.lineTo(x, currentY);
            currentX = x;
            controlKind = 0;
            return true;
        }

        private boolean vertical(boolean relative) {
            if (!readArguments(1)) {
                return false;
            }
            double y = relative ? values[0] + currentY : values[0];
            path.lineTo(currentX, y);
            currentY = y;
            controlKind = 0;
            return true;
        }

        private boolean cubic(boolean relative, boolean smooth) {
            if (!readArguments(smooth ? 4 : 6)) {
                return false;
            }
            int offset = smooth ? 0 : 2;
            double x1 = smooth ? reflectX(CUBIC) : values[0];
            double y1 = smooth ? reflectY(CUBIC) : values[1];
            double x2 = values[offset];
            double y2 = values[offset + 1];
            double x = values[offset + 2];
            double y = values[offset + 3];
            if (relative) {
                if (!smooth) {
                    x1 += currentX;
                    y1 += currentY;
                }
                x2 += currentX;
                y2 += currentY;
                x += currentX;
                y += currentY;
            }
            path.curveTo(x1, y1, x2, y2, x, y);
            controlX = x2;
            controlY = y2;
            controlKind = CUBIC;
            currentX = x;
            currentY = y;
            return true;
        }

        private boolean quadratic(boolean relative, boolean smooth) {
            if (!readArguments(smooth ? 2 : 4)) {
                return false;
            }
            int offset = smooth ? 0 : 2;
            double x1 = smooth ? reflectX(QUADRATIC) : values[0];
            double y1 = smooth ? reflectY(QUADRATIC) : values[1];
            double x = values[offset];
            double y = values[offset + 1];
            if (relative) {
                if (!smooth) {
                    x1 += currentX;
                    y1 += currentY;
                }
                x += currentX;
                y += currentY;
            }
            path.quadTo(x1, y1, x, y);
            controlX = x1;
            controlY = y1;
            controlKind = QUADRATIC;
            currentX = x;
            currentY = y;
            return true;
        }

        private double reflectX(int kind) {
            return controlKind == kind ? currentX * 2.0 - controlX : currentX;
        }

        private double reflectY(int kind) {
            return controlKind == kind ? currentY * 2.0 - controlY : currentY;
        }

        private boolean arc(boolean relative) {
            if (!readArguments(3)) {
                return false;
            }
            double radiusX = values[0];
            double radiusY = values[1];
            double rotation = values[2];
            int largeArc = readFlag();
            if (largeArc < 0) {
                return false;
            }
            int sweep = readFlag();
            if (sweep < 0) {
                return false;
            }
            if (!readArguments(2)) {
                return false;
            }
            double x = relative ? values[0] + currentX : values[0];
            double y = relative ? values[1] + currentY : values[1];
            appendArc(radiusX, radiusY, rotation, largeArc == 1, sweep == 1, x, y);
            currentX = x;
            currentY = y;
            controlKind = 0;
            return true;
        }

        private void appendArc(double radiusX, double radiusY, double rotation, boolean largeArc, boolean sweep, double x, double y) {
            double x1 = currentX;
            double y1 = currentY;
            if (x1 == x && y1 == y) {
                return;
            }
            double rx = Math.abs(radiusX);
            double ry = Math.abs(radiusY);
            if (rx == 0.0 || ry == 0.0) {
                path.lineTo(x, y);
                return;
            }
            double phi = Math.toRadians(rotation % 360.0);
            double cosPhi = Math.cos(phi);
            double sinPhi = Math.sin(phi);
            double dx = (x1 - x) / 2.0;
            double dy = (y1 - y) / 2.0;
            double dxp = cosPhi * dx + sinPhi * dy;
            double dyp = -sinPhi * dx + cosPhi * dy;
            // 用归一化比值配合 hypot 缩放半径，避免极小或混合量级半径平方时下溢/上溢产生 NaN。
            double scale = Math.hypot(dxp / rx, dyp / ry);
            if (!Double.isFinite(scale)) {
                path.lineTo(x, y);
                return;
            }
            if (scale > 1.0) {
                rx *= scale;
                ry *= scale;
                if (!Double.isFinite(rx) || !Double.isFinite(ry) || rx <= 0.0 || ry <= 0.0) {
                    path.lineTo(x, y);
                    return;
                }
            }
            double nx = dxp / rx;
            double ny = dyp / ry;
            double normSq = nx * nx + ny * ny;
            double coefficient = 0.0;
            if (normSq > 0.0) {
                coefficient = Math.sqrt(Math.max(0.0, (1.0 - normSq) / normSq));
                if (largeArc == sweep) {
                    coefficient = -coefficient;
                }
            }
            double centerXp = coefficient * (rx * ny);
            double centerYp = -coefficient * (ry * nx);
            double centerX = cosPhi * centerXp - sinPhi * centerYp + (x1 + x) / 2.0;
            double centerY = sinPhi * centerXp + cosPhi * centerYp + (y1 + y) / 2.0;
            double ux = (dxp - centerXp) / rx;
            double uy = (dyp - centerYp) / ry;
            double vx = (-dxp - centerXp) / rx;
            double vy = (-dyp - centerYp) / ry;
            if (!Double.isFinite(centerX) || !Double.isFinite(centerY)
                    || !Double.isFinite(ux) || !Double.isFinite(uy)
                    || !Double.isFinite(vx) || !Double.isFinite(vy)) {
                path.lineTo(x, y);
                return;
            }
            double startAngle = Math.atan2(uy, ux);
            double delta = Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy);
            if (sweep && delta < 0.0) {
                delta += Math.PI * 2.0;
            } else if (!sweep && delta > 0.0) {
                delta -= Math.PI * 2.0;
            }
            int segments = (int) Math.ceil(Math.abs(delta) / QUARTER_TURN);
            if (segments < 1) {
                segments = 1;
            }
            double step = delta / segments;
            AffineTransform transform = new AffineTransform();
            transform.translate(centerX, centerY);
            transform.rotate(phi);
            transform.scale(rx, ry);
            double angle = startAngle;
            for (int i = 0; i < segments; i++) {
                Arc2D segment = new Arc2D.Double(-1.0, -1.0, 2.0, 2.0, Math.toDegrees(-angle), Math.toDegrees(-step), Arc2D.OPEN);
                path.append(segment.getPathIterator(transform), true);
                angle += step;
            }
        }

        private boolean readArguments(int count) {
            for (int i = 0; i < count; i++) {
                double value = input.number();
                if (Double.isNaN(value)) return false;
                values[i] = value;
                input.separator();
            }
            return true;
        }

        private int readFlag() {
            char flag = input.peek();
            if (flag != '0' && flag != '1') return -1;
            input.take(flag);
            input.separator();
            return flag - '0';
        }

        private static boolean isCommand(char ch) {
            return switch (ch) {
                case 'M', 'm', 'L', 'l', 'H', 'h', 'V', 'v', 'C', 'c', 'S', 's', 'Q', 'q', 'T', 't', 'A', 'a', 'Z', 'z' -> true;
                default -> false;
            };
        }
    }
}
