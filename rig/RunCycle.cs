// Adapted from brocketdesign/cat-cursor, Windows sources, commit 320436985a25f86e9e4518ab54f4dce4d7f83117.
// https://github.com/brocketdesign/cat-cursor/tree/320436985a25f86e9e4518ab54f4dce4d7f83117/windows
using System.Runtime.InteropServices;
using System.Text.Json;
using static CakePet.Windows.CursorRig.M;

namespace CakePet.Windows.CursorRig;

internal static class RunCycle
{
    // Bake joint positions only. Both editor and resident host sample by pose,
    // so seeking or switching facing never advances another pet's simulation.
    private const int Count = 16;
    private static readonly Pose[] Cycle = Sample();

    private static Pose[] Sample()
    {
        var frames = new Pose[Count];
        Pose current = Pose.Rest, motion = default;
        const int substeps = 3;
        for (int step = 0; step < Count * substeps * 5; step++)
        {
            float phase = (step % (Count * substeps)) / (float)(Count * substeps);
            Pose goal = Pose.Rest;
            Run(ref goal, phase);
            Pose.Spring(ref current, ref motion, goal, 34, 0.025f / substeps);
            if (step % substeps == 0) frames[step / substeps % Count] = current;
        }
        return frames;
    }

    private static void Run(ref Pose p, float phase) {
        float w = phase * 2 * PI, s = sin(w), c = cos(w);
        p.hip = new V3(-18 - s * 4, 0, 29 + c * 4); p.chest = new V3(12 + s * 4, 0, 30 - c * 3); p.head = new V3(27 + s * 3, 0, 50 - c * 2.5f);
        p.lift = max(0, s) * 7;
        p.fl = new V3(14 + s * 20, 6, 5 + max(0, c) * 9); p.fr = new V3(14 + sin(w - 0.5f) * 20, -6, 5 + max(0, cos(w - 0.5f)) * 9);
        p.hl = new V3(-17 - s * 19, 6.5f, 5 + max(0, -c) * 7); p.hr = new V3(-17 - sin(w - 0.4f) * 19, -6.5f, 5 + max(0, -cos(w - 0.4f)) * 7);
        p.squash = s * 0.05f; p.tailUp = 0.6f + c * 0.2f; p.tailCurl = 0.07f + s * 0.05f; p.tailWave = 0.16f; p.earBack = 0.35f; p.hipR = 13.5f; p.chestR = 12.5f;
    }

    public static byte[] Render(JsonElement key, int side, int facing, Style? style = null)
    {
        int index = key.TryGetProperty("stride", out var frame) && frame.TryGetInt32(out var i)
            ? Math.Clamp(i, 0, Count - 1) : 0;
        var pose = Cycle[index];
        foreach (var item in key.GetProperty("joints").EnumerateObject())
        {
            var v = item.Value;
            var q = new V3(v[0].GetSingle(), v[1].GetSingle(), v[2].GetSingle());
            switch (item.Name)
            {
                case "hip": pose.hip = q; break;
                case "chest": pose.chest = q; break;
                case "head": pose.head = q; break;
                case "fl": pose.fl = q; break;
                case "fr": pose.fr = q; break;
                case "hl": pose.hl = q; break;
                case "hr": pose.hr = q; break;
                case "tailBase": pose.tailBase = q; break;
            }
        }
        float heading = facing < 0 ? -PI + .54f : -.54f;
        var rig = Rig.Build(pose, style ?? new Style(), heading, EyeMode.open, -1, index * (2 * PI / (3.2f * Count)));
        // Fixed ground and camera across all phases, with extra room behind the hips.
        return Renderer.Shared.Draw(rig, side, side / 142f, 120 - 71 - 13 * facing, 41);
    }
}
