// Adapted from brocketdesign/cat-cursor, Windows sources, commit 320436985a25f86e9e4518ab54f4dce4d7f83117.
// https://github.com/brocketdesign/cat-cursor/tree/320436985a25f86e9e4518ab54f4dce4d7f83117/windows
using System;
using System.Runtime.InteropServices;

namespace CakePet.Windows.CursorRig;

[StructLayout(LayoutKind.Sequential)]
struct V2 { public float x, y; public V2(float x, float y) { this.x = x; this.y = y; } }

[StructLayout(LayoutKind.Sequential)]
struct V3
{
    public float x, y, z;
    public V3(float x, float y, float z) { this.x = x; this.y = y; this.z = z; }
    public static V3 operator +(V3 a, V3 b) => new V3(a.x + b.x, a.y + b.y, a.z + b.z);
    public static V3 operator -(V3 a, V3 b) => new V3(a.x - b.x, a.y - b.y, a.z - b.z);
    public static V3 operator *(V3 a, float k) => new V3(a.x * k, a.y * k, a.z * k);
    public float Length => (float)Math.Sqrt(x * x + y * y + z * z);
    public V3 Unit => this * (1 / Length);
    public static V3 Cross(V3 a, V3 b) => new V3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x);
    public static V3 Mix(V3 a, V3 b, float t) => a + (b - a) * t;
}

[StructLayout(LayoutKind.Sequential)]
struct V4
{
    public float x, y, z, w;
    public V4(float x, float y, float z, float w) { this.x = x; this.y = y; this.z = z; this.w = w; }
    public V4(V3 v, float w) : this(v.x, v.y, v.z, w) { }
}

static class M
{
    public const float PI = (float)Math.PI;
    public static float sin(float a) => (float)Math.Sin(a);
    public static float cos(float a) => (float)Math.Cos(a);
    public static float abs(float a) => Math.Abs(a);
    public static float max(float a, float b) => Math.Max(a, b);
    public static float min(float a, float b) => Math.Min(a, b);
    public static float clamp(float x, float a, float b) => Math.Max(a, Math.Min(b, x));
    public static float clamp01(float x) => clamp(x, 0, 1);
    public static float smooth(float x) { float t = clamp01(x); return t * t * (3 - 2 * t); }
    public static float frac(float x) => x - (float)Math.Floor(x);
    public static float wrapAngle(float a) { float x = a % (2 * PI); if (x > PI) x -= 2 * PI; if (x < -PI) x += 2 * PI; return x; }
    public static float hypot(float a, float b) => (float)Math.Sqrt(a * a + b * b);
    public static double hypot(double a, double b) => Math.Sqrt(a * a + b * b);
    static readonly Random R = new Random();
    public static double random(double a, double b) { lock (R) return a + (b - a) * R.NextDouble(); }
}
