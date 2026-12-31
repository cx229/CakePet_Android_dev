using System.Text.Json.Nodes;

namespace CakePet.Core;

// A procedural clip occupies the same playback timeline as an image sequence.
// Only its name and per-frame displacement are serialized in the mode.
public sealed record SkeletalMotion(string Id, string Label, int DurationMs, int Dx, bool Loop)
{
    public static readonly SkeletalMotion[] All =
    [
        new("idle", "站立", 4000, 0, true),
        new("walk", "行走", 700, 2, true),
        new("run", "奔跑", 400, 3, true),
        new("sit", "坐下", 4200, 0, true),
        new("loading", "加载中", 3600, 0, true),
        new("sleep", "睡觉", 5400, 0, true),
        new("wake", "醒来", 900, 0, false),
        new("leftPaw", "左爪轻拍", 420, 0, false),
        new("rightPaw", "右爪轻拍", 420, 0, false),
        new("bothPaws", "双爪扑击", 500, 0, false),
        new("drag", "提起", 1600, 0, true),
        new("fall", "摔倒", 2600, 0, false),
        new("purr", "撒娇", 2000, 0, false),
        new("stretch", "伸懒腰", 1300, 0, false),
        new("meow", "叫唤", 1100, 0, false),
        new("roll", "翻滚", 1250, 2, true),
        new("play", "玩毛线球", 7500, 0, true),
        new("playMouse", "扑发条鼠", 5600, 0, true),
        new("playFeather", "拍羽毛", 6600, 0, true),
        new("playFish", "抱玩具鱼", 6400, 0, true),
    ];

    public int Count => (DurationMs + 24) / 25;
    public string Resource => "@motion/" + Id + ".cp3d.json";
    public static SkeletalMotion? Find(string? id) => All.FirstOrDefault(x => x.Id == id);
    public static SkeletalMotion? FromResource(string resource) =>
        resource.StartsWith("@motion/", StringComparison.Ordinal) ? All.FirstOrDefault(x => x.Resource == resource) : null;

    public Frame[] Frames(int dx, int dy)
    {
        var frames = new Frame[Count];
        for (int i = 0; i < frames.Length; i++)
        {
            int delay = Math.Min(25, DurationMs - i * 25);
            frames[i] = new Frame(Resource, new Interval(delay, delay), dx, dy, -1, null, "bottom", "none",
                i.ToString(System.Globalization.CultureInfo.InvariantCulture));
        }
        return frames;
    }

    public JsonObject Mode() => new()
    {
        ["type"] = "skeletal", ["motion"] = Id, ["dx"] = Dx,
        ["loopMode"] = Loop ? "infinite" : "off"
    };
}
