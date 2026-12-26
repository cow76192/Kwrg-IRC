#version 330

flat in vec4 vEdge;
flat in vec4 vMask;

out vec4 fragColor;

void main() {
    vec2 origin = floor(gl_FragCoord.xy);
    vec2 p0 = vEdge.xy - origin;
    vec2 p1 = vEdge.zw - origin;
    // 仅处理穿过当前像素行 [0, 1] 的线段（输入保证 p1.y > p0.y）。
    if (p1.y <= 0.0 || p0.y >= 1.0) discard;
    float dy = p1.y - p0.y;
    float t0 = clamp(-p0.y / dy, 0.0, 1.0);
    float t1 = clamp((1.0 - p0.y) / dy, 0.0, 1.0);
    float ya = mix(p0.y, p1.y, t0);
    float yb = mix(p0.y, p1.y, t1);
    float h = yb - ya;
    if (h <= 0.0) discard;

    float xa = mix(p0.x, p1.x, t0);
    float xb = mix(p0.x, p1.x, t1);
    float xMin = min(xa, xb);
    float xMax = max(xa, xb);
    float dx = xMax - xMin;
    float area;
    if (dx < 1e-6) {
        area = h * clamp(1.0 - 0.5 * (xMin + xMax), 0.0, 1.0);
    } else {
        float u0 = clamp(-xMin / dx, 0.0, 1.0);
        float u1 = clamp((1.0 - xMin) / dx, 0.0, 1.0);
        float xc0 = mix(xMin, xMax, u0);
        float xc1 = mix(xMin, xMax, u1);
        area = h * (u0 + (u1 - u0) * (1.0 - 0.5 * (xc0 + xc1)));
    }
    fragColor = vMask * area;
}
