#version 330
uniform sampler2D InSampler;
layout(std140) uniform Globals {
    ivec3 CameraBlockPos;
    vec3 CameraOffset;
    vec2 ScreenSize;
    float GlintAlpha;
    float GameTime;
    int MenuBlurRadius;
    int UseRgss;
};
in vec2 texCoord;
out vec4 fragColor;
void main() {
    vec2 srcSize = vec2(textureSize(InSampler, 0));
    vec2 px = 1.0 / max(srcSize, vec2(1.0));
    float scale = clamp(srcSize.y / max(ScreenSize.y, 1.0), 0.4, 1.0);
    float sharp = clamp(0.15 + (1.0 - scale) * 2.25, 0.20, 0.85);
    float peak = -1.0 / mix(8.0, 5.0, sharp);
    vec3 b = max(texture(InSampler, texCoord + vec2(0.0, -px.y)).rgb, vec3(0.0));
    vec3 d = max(texture(InSampler, texCoord + vec2(-px.x, 0.0)).rgb, vec3(0.0));
    vec3 e = max(texture(InSampler, texCoord).rgb, vec3(0.0));
    vec3 f = max(texture(InSampler, texCoord + vec2(px.x, 0.0)).rgb, vec3(0.0));
    vec3 h = max(texture(InSampler, texCoord + vec2(0.0, px.y)).rgb, vec3(0.0));
    vec3 mn = min(min(min(d, e), min(f, b)), h);
    vec3 mx = max(max(max(d, e), max(f, b)), h);
    vec3 amp = clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-5)), 0.0, 1.0);
    vec3 w = sqrt(max(amp, vec3(0.0))) * peak;
    vec3 denom = max(vec3(1.0) + 4.0 * w, vec3(1e-4));
    fragColor = vec4(clamp((e + (b + d + f + h) * w) / denom, 0.0, 1.0), 1.0);
}
