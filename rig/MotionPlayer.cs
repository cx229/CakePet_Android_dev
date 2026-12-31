using System.Drawing;

using System.Globalization;
using System.Runtime.CompilerServices;
using CakePet.Core;

namespace CakePet.Windows.CursorRig;

internal sealed class MotionPlayer(RolePackage package)
{
    private static readonly ConditionalWeakTable<RolePackage, MotionPlayer> Players = new();
    private readonly Style style = Style.Read(package.Appearance);
    private readonly Dictionary<(string, int), Animator[]> cycles = new();
    public static MotionPlayer For(RolePackage pack) => Players.GetValue(pack, static p => new MotionPlayer(p));

    public static Act Action(SkeletalMotion clip) => clip.Id switch
    {
        "playMouse" or "playFeather" or "playFish" => Act.play,
        _ => Enum.Parse<Act>(clip.Id)
    };

    public static void Start(Animator a, SkeletalMotion clip)
    {
        a.toys = clip.Id switch
        {
            "playMouse" => Plaything.mouse, "playFeather" => Plaything.feather,
            "playFish" => Plaything.fish, _ => Plaything.yarn
        };
        a.gait = clip.Id == "run" ? 2.5f : clip.Id == "walk" ? 1000f / clip.DurationMs : 1.5f;
        a.rollSpeed = 2 * MathF.PI / 1.25f;
        a.play(Action(clip), true);
    }

    // Seek by CakePet frame number. Instances can share samples without sharing playback clocks.
    private static Animator[] Sample(SkeletalMotion clip, int facing)
    {
        float angle = clip.Id is "walk" or "run" or "roll" ? -.54f : -.96f;
        var a = new Animator { heading = facing < 0 ? -MathF.PI - angle : angle };
        Start(a, clip);
        var frames = new Animator[clip.Count];
        if (clip.Loop)
        {
            // Warm the springs before crossing the loop seam. Sleep stays asleep on repeat.
            a.seek(clip.Id == "sleep" ? 1.25f : 0);
            if (clip.Id is "walk" or "run" or "roll")
                for (int i = 0; i < frames.Length * 3; i++) a.step(.025f);
        }
        if (clip.Id == "wake") { a.play(Act.sleep); a.seek(1.5f); Start(a, clip); }
        for (int i = 0; i < frames.Length; i++)
        {
            a.step(Math.Min(25,clip.DurationMs - i * 25) / 1000f);
            frames[i] = a.Snapshot();
        }
        return frames;
    }

    public byte[] Render(Frame frame, int side, int facing,bool overlay=false)
    {
        if(package.CatAt(frame) is {} cat)
            return CatSurface.Draw(cat,package.Appearance,side,facing,pack:package);
        if(package.HasCatAttachments&&SkeletalMotion.FromResource(frame.Resource)==null&&SkeletalRigAsset.IsAsset(frame.Resource))
        {
            var model=SkeletalRigAsset.Model(package.ResolveAsset(frame.Resource));
            if(CatPose.IsCat(model))
            {
                var pose=CatPose.Read(model.GetProperty("poses").GetProperty(frame.Pose??"idle"));
                return CatSurface.Draw(pose,package.Appearance,side,facing,pack:package);
            }
        }
        var clip = SkeletalMotion.FromResource(frame.Resource);
        if (clip == null)
            return SkeletalRigRenderer.Render(package.ResolveAsset(frame.Resource),frame.Pose,side,facing,style,package.Appearance);
        if (!cycles.TryGetValue((clip.Id, facing), out var states))
            cycles[(clip.Id, facing)] = states = Sample(clip, facing);
        int.TryParse(frame.Pose, NumberStyles.None, CultureInfo.InvariantCulture, out int index);
        return Draw(states[Math.Clamp(index,0,states.Length-1)], style, side,overlay);
    }

    public static unsafe byte[] Draw(Animator a, Style s, int side, bool bones = false)
    {
        var rig = Rig.Build(a.pose, s, a.heading + a.spin, a.eyes,
            a.act == Act.loading ? M.frac(a.time * 1.1f) : -1, a.time);
        // Keep a fixed floor while limbs, ears and the tail move.
        float span = Math.Max(162, 145 + 38 * (s.tail - 1) + 9 * (s.fluff - 1));
        if (s.animal == Animal.bunny) span = Math.Max(span, 120 + 45 * s.ears);
        if (a.act is Act.meow or Act.purr || s.accessory == Accessory.santa) span = Math.Max(span, 188);
        float scale = side / span, ox = Rig.OriginX - span / 2, oy = Rig.OriginY - 20;
        var pixels = Renderer.Shared.Draw(rig, side, scale, ox, oy);
        if (!bones && !Effects.Active(a)) return pixels;
        fixed (byte* data = pixels)
        {
            using var graphics = new Graphics();
            Effects.Setup(graphics, side, scale, ox, oy);
            Effects.Draw(graphics, a, rig, s, bones);
        }
        return pixels;
    }
}
