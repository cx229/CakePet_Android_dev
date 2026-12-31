// Adapted from brocketdesign/cat-cursor, Windows sources, commit 320436985a25f86e9e4518ab54f4dce4d7f83117.
// https://github.com/brocketdesign/cat-cursor/tree/320436985a25f86e9e4518ab54f4dce4d7f83117/windows
using System.Drawing;
using System.Text.Json;
namespace CakePet.Windows.CursorRig;

enum Animal { cat, fox, bunny, bear, dog }
enum Pattern { solid, tabby, tuxedo, patches, points, spots, socks }
enum Accessory { none, collar, bow, santa }

// One style is shared by all motions in a package. No reflection-based JSON on the AOT host.
internal sealed class Style
{
    public Animal animal = Animal.cat;
    public Pattern pattern = Pattern.socks;
    public string fur = "09090E";
    public string fur2 = "FCF6E6";
    public string inner = "5C3B52";
    public float eyeSize = 1.08f;
    public float pupilSize = 0.69f;
    public string eye = "FFB92E";
    public string pupil = "050406";
    public bool nose = false;
    public float chub = 1f;
    public float head = 1.055f;
    public float ears = 0.92f;
    public float tail = 1f;
    public float fluff = 1.12f;
    public Accessory accessory = Accessory.none;
    public string accessoryColor = "E25853";
    public float outlineWidth = 1f;
    public string outline = "FCFBF5";
    public string accent = "FA6887";
    public string word = "喵！";
    public string Says => word;

    public static Style Read(JsonElement root)
    {
        var s = new Style();
        if (root.ValueKind != JsonValueKind.Object) return s;
        string Text(string name, string fallback) =>
            root.TryGetProperty(name, out var e) && e.ValueKind == JsonValueKind.String ? e.GetString()! : fallback;
        string ColorCode(string name, string fallback)
        {
            var hex = Text(name, fallback).TrimStart('#');
            return hex.Length == 6 && hex.All(Uri.IsHexDigit) ? hex : fallback;
        }
        T Choice<T>(string name, T fallback) where T : struct, Enum =>
            Enum.TryParse<T>(Text(name, ""), true, out var x) && Enum.IsDefined(x) ? x : fallback;
        float Number(string name, float fallback, float low, float high) =>
            root.TryGetProperty(name,out var e) && e.ValueKind == JsonValueKind.Number &&
            e.TryGetSingle(out float v) && float.IsFinite(v) ? Math.Clamp(v, low, high) : fallback;
        s.animal = Choice("animal", s.animal);
        s.pattern = Choice("pattern", s.pattern);
        s.fur = ColorCode("fur", s.fur);
        s.fur2 = ColorCode("fur2", s.fur2);
        s.inner = ColorCode("inner", s.inner);
        s.eyeSize = Number("eyeSize", s.eyeSize, 0.6f, 1.4f);
        s.pupilSize = Number("pupilSize", s.pupilSize, 0.3f, 0.95f);
        s.eye = ColorCode("eye", s.eye);
        s.pupil = ColorCode("pupil", s.pupil);
        s.nose = root.TryGetProperty("nose",out var flag) && flag.ValueKind == JsonValueKind.True;
        s.chub = Number("chub", s.chub, 0.8f, 1.35f);
        s.head = Number("head", s.head, 0.8f, 1.25f);
        s.ears = Number("ears", s.ears, 0.5f, 1.5f);
        s.tail = Number("tail", s.tail, 0.4f, 1.3f);
        s.fluff = Number("fluff", s.fluff, 0.8f, 3f);
        s.accessory = Choice("accessory", s.accessory);
        s.accessoryColor = ColorCode("accessoryColor", s.accessoryColor);
        s.outlineWidth = Number("outlineWidth", s.outlineWidth, 0f, 2f);
        s.outline = ColorCode("outline", s.outline);
        s.accent = ColorCode("accent", s.accent);
        s.word = Text("word", s.word) is { Length: <= 16 } word ? word : s.word;
        return s;
    }

    public static Color Rgb(string hex, double alpha = 1)
    {
        int.TryParse(hex, System.Globalization.NumberStyles.HexNumber, null, out var v);
        return Color.FromArgb((int)(Math.Max(0, Math.Min(1, alpha)) * 255), v >> 16 & 255, v >> 8 & 255, v & 255);
    }
    public static V4 Vec(string hex) { var c = Rgb(hex); return new V4(c.R / 255f, c.G / 255f, c.B / 255f, 1); }
}
