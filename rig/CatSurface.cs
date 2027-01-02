using System.Drawing;
using System.Numerics;
using System.Text.Json;
using CakePet.Core;

namespace CakePet.Windows.CursorRig;

// One procedural surface in bone space for every cat/1 motion. All control
// points (including the ear tips and the tail spline) follow the same FK pass.
internal sealed partial class CatSurface
{
    private readonly Matrix3x2[] bones=new Matrix3x2[CatPose.Count];
    private readonly CatPose pose;
    private readonly Graphics g;
    // Optional editor hit geometry, expressed in rendered bitmap pixels.
    private Action<int,float[],float,float>? geometry;
    private readonly Pen line;
    private readonly float paw;
    private readonly float[] widths=[1,1,1,1,1,1,1];
    private readonly CatLook look;
    private readonly SolidBrush fur;
    private static readonly Color Paper=Color.White;
    private static Pen Stroke(Color color,float width)=>new(color,width)
        {LineJoin=LineJoin.Round,StartCap=LineCap.Round,EndCap=LineCap.Round};
    private static PointF P(Vector2 v)=>new(v.X,v.Y);
    private PointF At(int j,float x=0,float y=0)=>P(Vector2.Transform(new Vector2(x,y),bones[j]));
    private static RectangleF Box(PointF point,float rx,float ry)=>new(point.X-rx,point.Y-ry,rx*2,ry*2);
    private static PointF Offset(PointF p,float x,float y)=>new(p.X+x,p.Y+y);

    private CatSurface(Graphics g,Pen line,CatPose pose,JsonElement form,CatLook look,SolidBrush fur,int facing)
    {
        this.g=g;this.line=line;this.pose=pose;this.look=look;this.fur=fur;
        float Size(string name)=>form.ValueKind==JsonValueKind.Object && form.TryGetProperty(name,out var value)
            && value.ValueKind==JsonValueKind.Number && value.TryGetSingle(out float n) && float.IsFinite(n)
            ? Math.Clamp(n,.65f,1.35f) : 1;
        paw=Size("pawSize");
        if(form.ValueKind==JsonValueKind.Object&&form.TryGetProperty("tailWidths",out var sizes)
            &&sizes.ValueKind==JsonValueKind.Array&&sizes.GetArrayLength()==7)
            for(int i=0;i<7;i++)
                if(sizes[i].ValueKind==JsonValueKind.Number&&sizes[i].TryGetSingle(out float r)&&float.IsFinite(r))
                    widths[i]=Math.Clamp(r,.65f,1.35f);
        if(!pose.HasBody)return;
        // Tilt the whole face up in skull space. The jaw also drives the
        // bite, straw and attachment anchors, so they stay on the lip.
        bool outing=pose.Has("outing");
        float gaze=Math.Clamp(pose.Gaze,0,1);
        for(int i=0;i<bones.Length;i++)
        {
            var v=pose.Joint(i);
            // Compress at ground contact in roll space. Keep the endpoints
            // periodic across the last-to-first key, including blended frames.
            if(pose.Dizzy>0 && i>0)
            {
                float angle=pose.Joint(0).Z*MathF.PI/180;
                float tuck=pose.Dizzy*MathF.Cos(angle);
                float sway=pose.Dizzy*MathF.Sin(angle);
                switch(i)
                {
                    case 2: v.Y-=14*tuck; break;
                    case 3: v.Y+=10*tuck; break;
                    case 5: v.X-=(32+8*sway)*pose.Dizzy; v.Y+=(36+7*tuck)*pose.Dizzy; break;
                    // Fold the near elbow back and keep wrist 13 below the
                    // chin. Mirror the whole rig, never exchange wrist IDs.
                    case 12: v.X+=23*pose.Dizzy; v.Y+=46*pose.Dizzy-9*sway; break;
                    case 13: v.X+=13*pose.Dizzy; v.Y-=60*pose.Dizzy; break;
                    case 15: v.Y-=9*sway; break;
                    case 18: case 21: v.X+=10*tuck; v.Y-=7*sway; break;
                    case 26: v.Z+=3*sway; break;
                }
            }
            if(i is 8 or 9)
            {
                // Space the eyes around the moving muzzle, not the skull origin.
                float centre=pose.TurningFace||pose.Yaw!=0?(pose.Joint(8).X+pose.Joint(9).X)*.5f:0;
                v.X=centre+(v.X-centre)*Size("eyeSpacing")*(look.Gradient&&!SplitIris?1.045f:1);
                if(look.EyeStyle=="wolf")v.Y+=12;
                if(pose.TurningFace||pose.Yaw!=0)
                {
                    float mid=(pose.Joint(8).Y+pose.Joint(9).Y)*.5f;
                    v.Y=mid+Math.Clamp(v.Y-(look.EyeStyle=="wolf"?12:0)-mid,-1f,1f)+(look.EyeStyle=="wolf"?12:0);
                }
                v.Y-=42*gaze;
            }
            if(i==10)v.Y-=36*gaze;
            // The portrait fixes the exit through the lid. Map the length slider
            // to a shallower arc so even the shortest tail clears the rim.
            if(i>=24)v.X*=outing?1+.15f*(Size("tailLength")-1):Size("tailLength");
            float scale=i switch
            {
                5=>Size("headSize")*(1-.13f*pose.Dizzy),6 or 7=>Size("earSize"),8 or 9=>Size("eyeSize"),_=>1
            };
            var m=Matrix3x2.CreateScale(scale,scale*(i==5?pose.Squash:1))*
                Matrix3x2.CreateRotation(v.Z*MathF.PI/180)*Matrix3x2.CreateTranslation(v.X,v.Y);
            if(i==5)m=Matrix3x2.CreateScale(Size("headWidth"),1)*m;
            if(outing&&i==5)
            {
                float width=Size("headSize")*Size("headWidth");
                m=Matrix3x2.CreateScale(Math.Min(1,1.09f/width),Math.Min(1,1.12f/Size("headSize")))*m;
            }
            if(i==0)m=Matrix3x2.CreateScale(outing?1:Size("bodyWidth"),1)*m;
            bones[i]=i==0?m:m*bones[CatPose.Parent(i)];
            if(i>=24)ConstrainTail(i);
        }
        // A rotated, non-uniformly scaled ancestor can shear the eye basis.
        // Keep projected centres and head roll, but use one orthogonal basis
        // for the two lids. Manual eye tilt is applied later in Eye().
        if(pose.TurningFace||pose.Yaw!=0||gaze>0||look.EyeStyle=="yuan")
        {
            var axis=bones[9].Translation-bones[8].Translation;
            if(axis.LengthSquared()>.001f)
            {
                axis=Vector2.Normalize(axis);
                for(int i=8;i<=9;i++)
                {
                    ref var eye=ref bones[i];
                    float size=MathF.Sqrt(MathF.Abs(eye.GetDeterminant()));
                    eye.M11=eye.M22=axis.X*size;
                    eye.M12=axis.Y*size;eye.M21=-eye.M12;
                }
            }
        }
        if(pose.CurledUp)
        {
            // The eye pair no longer defines the screen axis in profile.
            bones[9]=Matrix3x2.CreateScale(.84f,1)*Matrix3x2.CreateRotation(-.68f)*bones[9];
            if(pose.RestStyle=="coil")bones[6]=Matrix3x2.CreateScale(.72f)*bones[6];
        }
        if(pose.RestStyle=="loaf")
        {
            bones[9]=Matrix3x2.CreateScale(.62f,1)*bones[9];
            bones[7]=Matrix3x2.CreateScale(.86f)*bones[7];
        }
        FitTailMotion();
        SideTail(Size("tailLength"));
        RestTail(Size("tailLength"));
    }

    private void FitTailMotion()
    {
        // Apply the roll and gait after FK so child offsets do not
        // accumulate. Attachments and the overlay share these points.
        float stride=pose.Side*(1-pose.Flat)*(1-Air);
        for(int j=23;j<=29;j++)
        {
            float u=(j-23)/6f;
            float arc=(167+96*u)*MathF.PI/180;
            float r=291-12*MathF.Sin(MathF.PI*u);
            var target=V(B(0,r*MathF.Cos(arc),r*MathF.Sin(arc)));
            var shift=pose.Procedural?Vector2.Zero:Vector2.TransformNormal(new Vector2(-22,32),bones[0])*stride*u*u;
            bones[j].Translation=Vector2.Lerp(bones[j].Translation+shift,target,pose.Dizzy);
        }
        // Reserve space for the tuft and its ink. Spread corrections
        // across the distal links instead of kinking the last segment.
        var tip=bones[29].Translation;
        var correction=Vector2.Clamp(tip,new Vector2(64),new Vector2(936))-tip;
        for(int j=24;j<=29;j++)
        {
            float u=(j-23)/6f;
            bones[j].Translation=Vector2.Clamp(bones[j].Translation+correction*u*u,
                new Vector2(60),new Vector2(940));
        }
    }

    // A sweep between two in-bounds poses may take the tip below the floor.
    // Slide each link along the boundary before solving its child. Smooth the
    // choice of direction near a perpendicular impact to avoid a sudden flip.
    private void ConstrainTail(int index)
    {
        Vector2 start=bones[index-1].Translation;
        Vector2 end=bones[index].Translation;
        if(end.X is >=60 and <=940 && end.Y is >=60 and <=940)return;
        Vector2 step=end-start;
        float length2=step.LengthSquared();
        float Slide(float normal,float tangent)
        {
            float available=MathF.Sqrt(Math.Max(0,length2-normal*normal));
            float excess=Math.Max(0,available-MathF.Abs(tangent));
            return tangent+excess*MathF.Tanh(tangent/12);
        }
        if(end.Y is <60 or >940)
        {
            end.Y=Math.Clamp(end.Y,60,940);
            end.X=start.X+Slide(end.Y-start.Y,step.X);
        }
        else
        {
            end.X=Math.Clamp(end.X,60,940);
            end.Y=start.Y+Slide(end.X-start.X,step.Y);
        }
        bones[index].Translation=Vector2.Clamp(end,new Vector2(60),new Vector2(940));
    }

    public static unsafe byte[] Draw(CatPose pose,JsonElement form,int side,int facing,bool overlay=false,RolePackage? pack=null,bool tailOnly=false,Action<int,float[],float,float>? geometry=null,bool useTrack=true)
    {
        if(useTrack&&pose.FrameLook.ValueKind==JsonValueKind.Object)form=pose.FrameLook;
        {
            using var graphics=new Graphics();
            var look=CatLook.Read(form);
            var original=pose;
            if(pose.MealArt is {} art)look=look with { Food=art };
            // The tug prop for these presets is always the white fish. Leave the saved
            // meal preference alone for the food icon and both feed modes.
            if((look.Still is "元咪" or "萤绒绒" or "薄荷猫" or "谐乐小喵" or "不死途"||look.Food is "萤绒绒" or "薄荷猫" or "谐乐小喵" or "不死途")&&(pose.Mode=="扒鱼"||pose.Has("catch")||pose.Has("pull")||pose.Has("recoil")))
                look=look with { Food="白酥" };
            CatPose? First(string id)=>pack!=null&&pack.Modes.TryGetValue(id,out var mode)&&mode.Frames.Count>0
                ?pack.CatAt(mode.Frames[0]):null;
            if(pose.Mode=="扒鱼")
            {
                if(look.MilkTea&&First("趴着") is {} prone)pose=pose.DrinkOnGround(prone);
                else if(pose.Has("recoil"))pose=First("快速向左提起")??pose;
                else if(pose.Flat>.99f&&!pose.Has("catch")&&!pose.Has("pull"))pose=First("趴着")??pose;
            }
            // The first ledge exposure is a reveal from below. Use the
            // second, closed-eye key for both so the face never slides sideways.
            float drop=0;
            if(pose.Mode=="探头中"&&pack!=null&&pack.Modes.TryGetValue("探头中",out var entry)&&
                entry.Frames.Count==2&&pack.CatAt(entry.Frames[0]) is {} start&&
                pack.CatAt(entry.Frames[1]) is {} end&&end.Squash>start.Squash)
            {
                drop=138*Math.Clamp((end.Squash-pose.Squash)/(end.Squash-start.Squash),0,1);
                pose=end;
            }
            using var pen=Stroke(look.Line,look.Stroke);
            using var fur=new SolidBrush(look.Fur);


            float scale=side/1000f;
            if(pose.Has("outing"))facing=1;
            using var view=new Matrix(facing<0?-scale:scale,0,0,scale,facing<0?side:0,0);
            graphics.Transform=view;
            if(drop>0)graphics.TranslateTransform(0,drop);
            var cat=new CatSurface(graphics,pen,pose.WithEyes(original.Eyes,original.PreviousEyes,original.EyeProgress),form,look,fur,facing){foodPicture=original.MealPicture??pack?.Picture(look.Food)};
            cat.geometry=geometry;
            if(geometry!=null && pose.HasBody)
            {
                using var screen=graphics.Transform;
                for(int i=0;i<cat.bones.Length;i++){
                    var b=cat.bones[i]*screen.M;
                    geometry(i,[b.M11,b.M12,b.M21,b.M22,b.M31,b.M32],0,0);
                }
            }
            bool carton=pose.Comic?.Gesture=="boxNap"&&pose.HasBody;
            var scene=carton?graphics.Save():null;
            if(carton)
            {
                if(!tailOnly)cat.DrawCarton(false);
                var (x,y,size)=cat.CartonPlacement();
                graphics.TranslateTransform(x,y);
                graphics.ScaleTransform(size,size);
            }
            if(tailOnly)
            {
                if(pose.HasBody)cat.Body(true);
                if(overlay&&pose.HasBody)cat.Overlay(true);
                return [];
            }
            using var pawMask=(look.TrailScarf||look.TravelerPendant||look.Bell||look.Bow||look.GoldRibbon||look.TasselCollar||look.StarCollar||look.CrescentCollar||look.PetalCollar||look.StarCape||look.Scarf)&&pose.Hang>0 ? new GraphicsPath(FillMode.Winding) : null;
            cat.collarPawMask=pawMask;
            cat.Layers(form,pack,-1);
            if(pose.HasBody)
            {
                if(look.FeatherWings)cat.FeatherWings(false);
                // Tuck the halo behind the curled tail, but keep it in front of the outing box.
                if(look.SongHalo&&!pose.Has("outing")&&!pose.CurledUp)cat.SongHalo();
                if(pose.Has("outing"))cat.Outing(form);else cat.Body();
                if(look.FeatherWings)cat.FeatherWings(true);
                if(look.SongHalo&&(pose.Has("outing")||pose.CurledUp))cat.SongHalo();
                if(look.Scarf&&pose.RestAmount<.65f)cat.CoffeeScarf();
                cat.Layers(form,pack,0);
                if(!pose.Has("shake"))cat.Head();
                cat.Forelimbs();
                if(pose.Reclining)cat.SideArm();
                if(pose.CurledUp&&pose.RestAmount>.76f)cat.Tail(true);
                if(pose.Sip>0)cat.SipTea(cat.At(10),pose.Sip,true);
            }
            cat.Layers(form,pack,1);
            if(pose.HasBody&&pose.Has("outing"))cat.OutingSign();
            if(scene!=null)
            {
                if(overlay)cat.Overlay();
                graphics.Restore(scene);
                cat.DrawCarton(true);
            }
            cat.Comics(original,scale,facing,drop);
            if(!carton&&overlay&&pose.HasBody)cat.Overlay();
        }
        return [];
    }

    // A closed cage of cubic spans. Keep the same sample order along every
    // contour so the breaks in the pen line travel with the material.
    private sealed class Contour(PointF start)
    {
        public readonly List<PointF> Points=[start];
        public void To(PointF a,PointF b,PointF c,int count=20)
        {
            var p=Points[^1];
            for(int i=1;i<=count;i++)
            {
                float t=i/(float)count;
                Points.Add(Mix(Mix(Mix(p,a,t),Mix(a,b,t),t),Mix(Mix(a,b,t),Mix(b,c,t),t),t));
            }
        }
    }
    private static PointF Mix(PointF a,PointF b,float t)=>new(a.X+(b.X-a.X)*t,a.Y+(b.Y-a.Y)*t);
    private static Vector2 V(PointF p)=>new(p.X,p.Y);
    private static Color Fade(Color ink,float t)=>Color.FromArgb((int)(255*Math.Clamp(t,0,1)),ink);
    private Color Detail=>look.Detail;
    private Color Black=>look.Line;
    private PointF B(int j,float x,float y)=>P(bones[j].Translation+Vector2.TransformNormal(new Vector2(x,y),bones[0]));
    private void Trace(List<PointF> p,Pen pen,int first,int last)
    {
        if(last>first)g.DrawLines(pen,p.GetRange(first,last-first+1).ToArray());
    }
    private void Dot(PointF c,float r=5)
    {
        using var dot=new SolidBrush(look.Line);
        g.FillEllipse(dot,Box(c,r,r*.93f));
    }
    private static Vector2 Unit(Vector2 v)=>v.LengthSquared()>.001f?Vector2.Normalize(v):Vector2.UnitX;

    private void Body(bool tailOnly=false)
    {
        float side=pose.Side,peek=pose.Peek,hang=pose.Hang,flat=pose.Flat,leap=pose.Reach,curl=pose.Dizzy;
        float upright=Math.Max(0,1-side-peek-hang-curl);
        if(peek<=0)Tail(false);
        if(pose.FoldedRest)
        {
            if(!tailOnly)FoldedSkin();
            if(pose.RestStyle=="loaf"||tailOnly&&pose.CurledUp)Tail(true);
            return;
        }
        if(pose.Reclining||pose.LongStretch)
        {
            if(!tailOnly){if(pose.LongStretch)StretchSkin();else SideSkin();}
            return;
        }
        if(pose.Landing>=0){if(!tailOnly)LandingBody(pose.Landing);return;}

        // The spine carries the back. The free edges are weighted to the
        // pelvis, shoulder girdle and knees, including when the limbs fold.
        var top=B(2,4-25*peek,-147-27*side+14*flat+24*peek+30*hang);
        top=Mix(top,B(3,-170,-156),curl);
        var right=Mix(B(1,222,55),B(3,180,66),side+peek);
        right=Mix(right,B(1,181,-8),hang);
        right=Mix(right,B(3,169,-179),curl);
        var lowerR=Mix(pose.Procedural?B(1,140,133):B(22,0,59),B(3,122,129),side);
        lowerR=Mix(lowerR,B(16,56,42),flat);
        lowerR=Mix(lowerR,B(3,233,82),peek);
        lowerR=Mix(lowerR,B(1,68,122),hang);
        lowerR=Mix(lowerR,B(1,80,160),curl);
        var lowerL=Mix(pose.Procedural?B(1,-138,125):B(19,9,60),B(1,-73,135),side);
        lowerL=Mix(lowerL,B(19,-23,35),flat);
        lowerL=Mix(lowerL,B(1,-123,99),peek);
        lowerL=Mix(lowerL,B(19,32,49),hang);
        lowerL=Mix(lowerL,B(1,-193,24),curl);
        var left=B(1,-187+57*side+60*peek+35*hang,9+30*side+69*peek-29*hang);
        left=Mix(left,B(19,-43,-20),hang);
        left=Mix(left,B(1,-253,-136),curl);
        var c=new Contour(top);
        c.To(Mix(B(2,108+31*side,-144-32*side+15*flat),B(3,-51,-161),curl),
             Mix(Mix(B(1,201,-78),B(3,185,-122),side+peek),B(3,110,-330),curl),right);
        c.To(OffsetRoot(right,0,56-34*side+151*curl),OffsetRoot(lowerR,61-51*side+144*curl,0),lowerR);

        // One uninterrupted abdomen; the four feet have their own outlines.
        float step=Math.Max(0,side-flat);
        float sag=6+15*step+16*hang;
        c.To(OffsetRoot(Mix(lowerR,lowerL,.27f),0,sag),
             OffsetRoot(Mix(lowerR,lowerL,.73f),0,sag),lowerL,60);
        int end=c.Points.Count-1;
        c.To(Mix(OffsetRoot(lowerL,-48+47*peek+42*step-12*curl,-5+6*peek-63*curl-31*step),B(19,-10,51),hang),
             Mix(OffsetRoot(left,-8,62-46*peek+27*curl-25*step),B(19,-61,14),hang),left);
        c.To(Mix(OffsetRoot(left,29-30*side+104*curl,-95-47*side-46*peek+76*curl),B(19,-56,-93),hang),
             Mix(OffsetRoot(top,-140-16*side,-6-61*curl),B(19,45,-20),hang),top);
        if(pose.Procedural&&side>0)Fit(c.Points,StrideBody(),side);
        if(pose.Procedural&&hang>0)Fit(c.Points,CarryBody(),hang);
        float flying=Air;
        if(flat>0&&leap>0&&!pose.Has("pull")&&!pose.Has("catch"))
        {
            // Blend matching contour samples directly on touchdown.
            var down=ProneBody();
            Fit(down.Points,AirBody(),leap/(flat+leap));
            Fit(c.Points,down,Math.Min(1,flat+leap));
        }
        else if(flying>0)Fit(c.Points,AirBody(),flying);
        else if(flat>0&&!pose.Has("pull")&&!pose.Has("catch"))Fit(c.Points,ProneBody(),flat);
        if(peek>0)Fit(c.Points,PeekBody(),peek);
        if(curl>0)Fit(c.Points,Coil(),curl);
        bool pulling=pose.Has("pull")||pose.Has("catch")||pose.Has("recoil");
        if(pulling)Fit(c.Points,PullBody(pose.Has("recoil")),1);
        RestOutline(c.Points);
        if(tailOnly)
        {
            if(peek<=0&&pose.TailFront>.01f)Tail(true,c.Points);
            return;
        }
        if(peek>0)PeekPaws(peek);
        using var limbs=pulling?new GraphicsPath():LimbSkin();
        if(limbs.PointCount>0)
        {
            using var border=Stroke(look.Line,look.Stroke*1.85f);
            g.DrawPath(border,limbs);
            g.FillPath(fur,limbs);
            if(look.TintedPaws)MintTip(limbs,B(22,0,14*paw));
        }
        Coat(c.Points,2);
        var contourState=g.Save();
        // In stride the only separate contour is the far hind paw.
        // Its upper edge must stay behind the ink of the abdomen.
        if(limbs.PointCount>0&&(!pose.Procedural||side<.5f||hang>.4f))
            g.SetClip(limbs,CombineMode.Exclude);
        if(pose.Fur>.25f)
        {
            Bristle(c.Points,0,40,pose.Fur);
            Bristle(c.Points,end+1,end+40,pose.Fur);
            Trace(c.Points,line,40,end+1);
        }
        else
        {
        if(pose.Procedural&&step>.5f)Trace(c.Points,line,0,end+16);
        else
        {
            Trace(c.Points,line,0,31);Dot(c.Points[33]);Trace(c.Points,line,35,end+16);
        }
        Trace(c.Points,line,end+17,end+36);Dot(c.Points[end+37],4);Trace(c.Points,line,end+39,end+40);
        }
        g.Restore(contourState);
        if(pose.Has("pull")||pose.Has("catch"))
        {
            var notch=PullNotch;
            if(look.GoldGuard)
            {
                // Use the exact curved toes from PullBody, stopping at the shared notch.
                using var toe=new GraphicsPath();
                toe.AddBezier(notch,B(13,27,46),B(13,-36,47),B(13,-49,-13));
                toe.AddLine(B(13,-49,-13),B(13,27,-37));
                GoldGuard(toe,(x,y)=>B(13,x,y),1,-9);
                Trace(c.Points,line,40,60);
            }
            using var seam=Stroke(Detail,8);
            g.DrawBezier(seam,notch,OffsetRoot(notch,2,-10),OffsetRoot(notch,1,-21),OffsetRoot(notch,-3,-32));
        }
        if(flat>.01f&&!pulling)
        {
            float stretch=Math.Clamp((At(18).Y-At(19).Y+69)/43,0,1);
            using var crease=Stroke(Fade(Detail,stretch*flat),8);
            g.DrawBezier(crease,B(18,-15,0),B(18,-14,9),B(18,-12,19),B(18,-7,29));
        }
        var pawState=g.Save();
        if(pose.Procedural&&upright>.02f)
        {
            using var bodyClip=new GraphicsPath();
            bodyClip.AddPolygon(c.Points.ToArray());
            g.SetClip(bodyClip,CombineMode.Intersect);
        }
        Paws(upright*(1-pose.RestAmount),hang,curl);
        g.Restore(pawState);
        SleepingPaws();
        if((!pose.CurledUp||pose.RestAmount<=.76f)&&peek<=0&&pose.TailFront>.01f)Tail(true,c.Points);
    }

    private PointF OffsetRoot(PointF p,float x,float y)=>P(V(p)+Vector2.TransformNormal(new Vector2(x,y),bones[0]));

    // A tapered ribbon, with its two edges bound to the same seven joints.
    // Catmull-Rom weights blend the tangent and radius across each joint.
    // Radii in design units, before outline. The terminal dome extends past
    // the seventh control point, so the widest section sits on link five.
    private static readonly float[] FreeRadii=[30,31,37,44,51,60,60];
    private static readonly float[] LapRadii=[43,43,42,43,46,51,50];
    private static float TailRadius(float[] radii,int link,float t)
    {
        float Slope(int k)
        {
            if(k==0||k==6)return 0;
            float a=radii[k]-radii[k-1],b=radii[k+1]-radii[k];
            return a*b<=0?0:2*a*b/(a+b);
        }
        float smooth=t*t*(3-2*t);
        return radii[link]*(1-smooth)+radii[link+1]*smooth
            +t*(1-t)*((1-t)*Slope(link)-t*Slope(link+1));
    }

    private void Tail(bool front,List<PointF>? body=null)
    {
        // Both passes sample exactly the same ribbon during a sweep. The
        // occlusion boundary moves out from the root after the paws clear.
        if(pose.SideCurl>0)
        {
            float depth=Math.Clamp((pose.SideCurl-.54f)/.4f,0,1);
            if(!front&&depth<=0||front&&depth>=1)return;
            if(!front){TailRibbon(false,0,null,true);return;}
            var saved=g.Save();
            try
            {
                if(depth>0)
                {
                    var root=bones[23].Translation;
                    float plane=root.X-125+depth*(pose.Comic?.Side==1?810:315);
                    g.SetClip(new RectangleF(plane,-200,1500,1400),CombineMode.Intersect);
                }
                TailRibbon(true,5,body,true);
            }
            finally {g.Restore(saved);}
            return;
        }
        float layer=pose.Procedural?.68f:.92f;
        if(!front && pose.TailFront>=layer)return;
        int begin=front?Math.Clamp((int)(59-54*pose.TailFront),5,56):0;
        if(front&&pose.Procedural)
        {
            if(pose.TailFront<layer)return;
            begin=5;
        }
        TailRibbon(front,begin,body,false);
    }

    private void TailRibbon(bool front,int begin,List<PointF>? body,bool sweep)
    {
        var edgeA=new List<PointF>();var edgeB=new List<PointF>();
        const int last=CatPose.TailSteps;
        Span<Vector2> nodes=stackalloc Vector2[last+1];
        Vector2 Joint(int n)=>bones[23+Math.Clamp(n,0,6)].Translation;
        for(int n=0;n<=last;n++)
        {
            int k=Math.Min(5,n/4);
            float t=(n-4*k)*.25f;
            var a=Joint(k-1);var b=Joint(k);var c=Joint(k+1);var d=Joint(k+2);
            var axis=Unit(c-b);
            float f=n/(float)last;
            // Interpolate the cage, then apply filtered local deflection.
            var center=b+.5f*t*((c-a)+t*((2*a-5*b+4*c-d)+t*(3*(b-c)+d-a)));
            float flex=(pose.TailOffset(n)+pose.TipFlex*f*.25f)*MathF.Sin(MathF.PI*f);
            nodes[n]=center+new Vector2(-axis.Y,axis.X)*flex;
        }
        float seat=pose.Procedural?Math.Clamp((pose.TailFront-.7f)/.3f,0,1):0;
        float stride=pose.Procedural?Math.Clamp(pose.Side*(1-pose.Hang),0,1):0;
        float prone=pose.Has("pull")||pose.Has("catch")?0:Math.Clamp(pose.Flat,0,1);
        float plush=Math.Clamp(stride+seat+prone+(pose.Procedural?pose.Hang:0),0,1);
        if(!front)
        {
            // Sink the open cross-section into the pelvis, including authored
            // crawl keys. Fade the correction before the second tail link.
            float tuck=Math.Max(.54f,Math.Clamp(pose.TailFront*4,0,1));
            int hidden=sweep?2:7;
            for(int n=0;n<hidden;n++)
            {
                float u=1-n/(float)hidden;
                nodes[n]=Vector2.Lerp(nodes[n],bones[1].Translation,tuck*u*u);
            }
        }
        Vector2 dir=default;
        float radius=0;
        for(int i=begin;i<=60;i++)
        {
            float pos=i*last/60f;
            int k=Math.Min(last-1,(int)pos);float t=pos-k;
            var a=nodes[Math.Max(0,k-1)];var b=nodes[k];var c=nodes[k+1];var d=nodes[Math.Min(last,k+2)];
            var u=c-a;var v=2*a-5*b+4*c-d;var w=3*(b-c)+d-a;
            var center=b+.5f*t*(u+t*(v+t*w));
            dir=Unit(u+2*t*v+3*t*t*w);
            var normal=new Vector2(-dir.Y,dir.X);
            float f=i/60f;
            // A narrow flexible base, soft midsection and an asymmetric tuft.
            float tip=MathF.Exp(-MathF.Pow((f-.89f)/.21f,2));
            float sit=pose.TailFront;
            float loose=(1-sit)*(1-pose.Dizzy);
            float bloom=MathF.Sin(MathF.PI*f);
            int link=Math.Min(5,i/10);
            float blend=(i-link*10)*.1f;
            float width=widths[link]+(widths[link+1]-widths[link])*blend;
            radius=width*(26+12*MathF.Sin(f*2.7f)+17*tip+sit*(14-5*f)
                +pose.Dizzy*(21-11*f)+loose*(7+9*bloom));
            float tuft=MathF.Exp(-MathF.Pow((f-.84f)/.29f,2));
            float free=TailRadius(FreeRadii,link,blend);
            float rounded=width*(free+(TailRadius(LapRadii,link,blend)-free)*seat);
            radius+=(rounded-radius)*plush;
            if(look.BrushTail)
            {
                // A brush swells behind the root. Compress its coat over the paws
                // and in a roll, without changing the animated centreline.
                float contact=Math.Clamp(sit+.65f*pose.Dizzy+.45f*prone,0,1);
                float gain=.42f-.27f*contact;
                radius*=1+gain*TailRadius(BrushVolume,link,blend);
            }
            radius=Math.Min(radius,Math.Max(12,Math.Min(Math.Min(center.X,1000-center.X),
                Math.Min(center.Y,1000-center.Y))-6));
            center+=normal*(MathF.Sin(6*f)*4+tip*6)*(1-pose.TailFront)*(1-pose.Dizzy);
            // Project the contact side onto the floor without flattening the lifted edge.
            float bias=plush*(2*bloom-2*tuft)*normal.Y;
            var p=center+normal*(radius+bias);
            var q=center-normal*(radius-bias);
            float floor=Math.Clamp(seat+prone,0,1);
            float settle=Math.Clamp((f-.24f)*4,0,1);
            if(seat>0)
            {
                // The underside carries slightly more fur than the inside of the curl.
                p.Y+=seat*settle*(5+3*tuft);
                float rest=989-39*(f-.66f)*(f-.66f);
                // Contact can compress the coat but must never pull a rising segment down.
                p.Y-=Math.Max(0,p.Y-rest)*seat*settle;
                q.Y+=seat*(2*bloom-3*tuft);
            }
            if(floor>0)
            {
                p.Y-=Math.Max(0,p.Y-988)*floor;
                q.Y-=Math.Max(0,q.Y-988)*floor;
            }
            edgeA.Add(P(p));edgeB.Add(P(q));
        }
        using var stroke=Stroke(Black,look.Stroke);
        using var ink=Stroke(Detail,7+3*seat);
        var cap=new Contour(edgeA[^1]);
        if(look.BrushTail)BrushTip(cap,edgeB[^1],dir);
        else if(plush>0)
        {
            // Join two quarter arcs at the nose with a shared tangent.
            var a=V(edgeA[^1]);var b=V(edgeB[^1]);
            var half=(a-b)*.5f;
            float reach=radius*(.96f-.02f*seat);
            var nose=(a+b)*.5f+dir*reach+half*.035f;
            var lead=Unit(a-V(edgeA[^3]))*(reach*.58f);
            var trail=Unit(b-V(edgeB[^3]))*(reach*.53f);
            cap.To(P(a+lead),P(nose+half*.55f),P(nose),10);
            cap.To(P(nose-half*.55f),P(b+trail),edgeB[^1],10);
        }
        else
        {
            var handle=dir*(1.34f*radius);
            cap.To(P(V(edgeA[^1])+handle),P(V(edgeB[^1])+handle*.84f),edgeB[^1]);
        }
        var shell=edgeA.Concat(cap.Points).Concat(edgeB.AsEnumerable().Reverse()).ToArray();
        g.FillPolygon(fur,shell);
        if(look.JadeStreak||look.IndigoTail)TravelerTail(edgeA,edgeB,shell);
        else if(look.WhiteTip)PaleTailMark(edgeA,edgeB,cap.Points,begin);
        else if(look.CloudTail)CloudTail(edgeA,edgeB,cap.Points,begin,shell,front||sweep);
        else if(look.LilacTail)LilacTail(edgeA,edgeB,cap.Points,begin,shell);
        else if(look.SeafoamTail)SeafoamTail(edgeA,edgeB,cap.Points,begin);
        else if(look.JadeTail||look.GlowTail)MintTail(edgeA,edgeB,shell);
        if(look.WrapTail)TailWrap(edgeA,edgeB,begin,shell);
        else if(look.FineStripes&&!look.Stars)FineTail(edgeA,edgeB,begin,shell);
        else if(look.Stars)Constellation(edgeA,edgeB,begin,shell);
        else if(look.Pattern is "tabby" or "spots")
        {
            using var bands=new SolidBrush(look.Mark);
            foreach(int n in new[]{14,32,49})
            {
                int start=Math.Max(0,n-begin),stop=Math.Min(60,n+6)-begin;
                if(stop<=start)continue;
                var strip=edgeA.GetRange(start,stop-start+1).Concat(edgeB.GetRange(start,stop-start+1).AsEnumerable().Reverse());
                g.FillPolygon(bands,strip.ToArray());
            }
        }
        if(look.BrassRing)BrassRing(edgeA,edgeB,begin);
        if(front&&(pose.CurledUp||pose.RestStyle=="loaf"))
        {
            // Continue the outside of the haunch down into the tail.
            var start=pose.CurledUp?B(1,-149,-32):B(1,-151,1);
            var tangent=Unit(V(edgeA[6])-V(edgeA[4]));
            var handle=P(V(edgeA[5])-tangent*31);
            using var join=new GraphicsPath();
            join.AddBezier(start,OffsetRoot(start,-5,34),handle,edgeA[5]);
            join.AddLine(edgeB[5],B(1,-87,-27));
            g.FillPath(fur,join);
            g.DrawBezier(stroke,start,OffsetRoot(start,-5,34),handle,edgeA[5]);
            Trace(edgeA,stroke,5,edgeA.Count-1);
            Trace(edgeB,ink,7,edgeB.Count-1);
        }
        else if(front && (sweep||pose.Procedural||pose.TailFront>.85f) && edgeA.Count>16)
        {
            var root=B(23,-26,8-16*seat);
            // Join the actual haunch, carrying its tangent into the ribbon.
            var tangent=new Vector2(-.35f,1);
            if(body!=null)
            {
                int closest=body.Count-20;
                for(int n=closest+1;n<body.Count-1;n++)
                    if(Vector2.DistanceSquared(V(body[n]),V(root))<Vector2.DistanceSquared(V(body[closest]),V(root)))closest=n;
                root=body[closest];
                tangent=Unit(V(body[closest-1])-V(body[closest+1]));
            }
            var outer=V(edgeA[3]);var into=Unit(V(edgeA[5])-outer);
            float arm=Vector2.Distance(V(root),outer)*.47f;
            tangent=Unit(Vector2.Lerp(tangent,new Vector2(-1,.23f),seat*.85f));
            using var join=new GraphicsPath();
            join.AddBezier(root,P(V(root)+tangent*arm),P(outer-into*arm),edgeA[3]);
            join.AddLine(edgeA[3],edgeB[3]);
            join.AddLine(edgeB[3],Mix(root,B(1,0,0),.32f));
            g.FillPath(fur,join);
            g.DrawBezier(stroke,root,P(V(root)+tangent*arm),P(outer-into*arm),edgeA[3]);
            Trace(edgeA,stroke,3,edgeA.Count-1);
            var inner=Mix(root,edgeB[11],.46f);
            g.DrawBezier(ink,inner,OffsetRoot(inner,17,25),OffsetRoot(edgeB[16],-36,1),edgeB[16]);
            if(seat>.95f && edgeB.Count>29)
            {
                Trace(edgeB,ink,16,23);
                Trace(edgeB,ink,26,edgeB.Count-1);
            }
            else Trace(edgeB,ink,16,edgeB.Count-1);
        }
        else
        {
            Trace(edgeA,stroke,0,edgeA.Count-1);
            Trace(edgeB,stroke,0,edgeB.Count-1);
        }
        if(look.BrushTail){Trace(cap.Points,stroke,0,cap.Points.Count-1);return;}
        Trace(cap.Points,stroke,0,4);Dot(cap.Points[6],4.5f);
        Trace(cap.Points,stroke,8,12);Dot(cap.Points[14],4);Trace(cap.Points,stroke,16,20);
        Dot(cap.Points[7],4);
    }

    private GraphicsPath? collarPawMask;

    private void ProtectPaw(GraphicsPath shape,bool reverse=false)
    {
        if(collarPawMask==null)return;
        // Union the pads even when opposite-facing wrists overlap. Include
        // the stroke without widening an open contour into a hollow path.
        var box=shape.GetBounds();
        float x=box.Left+box.Width*.5f,y=box.Top+box.Height*.5f;
        using var padding=new Matrix(1.12f,0,0,1.14f,-.12f*x,-.14f*y);
        using var mask=(GraphicsPath)shape.Clone();
        mask.Transform(padding);
        if(reverse)mask.Reverse();
        collarPawMask.AddPath(mask,false);
        collarPawMask.CloseFigure();
    }

    private GraphicsState ProtectPaws()
    {
        var state=g.Save();
        if(collarPawMask is {PointCount: >0})g.SetClip(collarPawMask,CombineMode.Exclude);
        return state;
    }

    private void Head()
    {
        if(pose.CurledUp){CurledHead();return;}
        // One weighted face cage. Ear bases also follow the temple so moving
        // an ear preserves the cheek and the short bridge above the eyes.
        float yaw=pose.Yaw,side=pose.Side,down=Math.Max(pose.Flat,pose.RestAmount),raised=pose.Hang;
        PointF H(float x,float y)=>At(5,x,y);
        PointF E(int ear,float x,float y,float weight)=>Mix(H((ear==6?-123:123)+x,-119+y),At(ear,x,y),weight);
        var l=Mix(H(-24,-130),E(6,91,-12,1),.35f);
        var r=Mix(H(34,-131),E(7,-87,-12,1),.35f);
        var edgeR=E(7,48-10*yaw,25,.8f);
        var edgeL=E(6,-47+6*yaw,23,.82f);
        var chinR=H(148+9*side,116+12*down);
        var chinL=H(-152,114-12*side+9*down);
        var c=new Contour(l);
        c.To(H(-10,-132+10*pose.HeadPitch),H(10,-131+10*pose.HeadPitch),r);
        // Both ear profiles keep the same 20 samples and ear roots. The rest
        // of the head, expressions and attachment anchors keep their indices.
        if(look.WolfEars)
        {
            var peak=E(7,25,-107,1);
            c.To(E(7,-48,-58,1),E(7,0,-99,1),peak,10);
            c.To(E(7,38,-96,1),E(7,58,-15,1),edgeR,10);
        }
        else c.To(E(7,-28,-81,1),E(7,11,-102,1),edgeR);
        c.To(H(213,3),H(229+9*yaw,80),chinR);
        c.To(H(111,143+down*3),H(65,148),H(0,148));
        c.To(H(-63,148),H(-111,143-12*side),chinL);
        c.To(H(-229,76-20*side),H(-213,-3),edgeL);
        if(look.WolfEars)
        {
            var peak=E(6,-25,-107,1);
            c.To(E(6,-58,-15,1),E(6,-38,-96,1),peak,10);
            c.To(E(6,0,-99,1),E(6,48,-58,1),l,10);
        }
        else c.To(E(6,-11,-102,1),E(6,25,-94,1),l);

        if(pose.RestStyle=="loaf")
        {
            // A narrower far temple and a fuller near cheek on the lowered head.
            var jaw=new Contour(edgeR);
            jaw.To(H(191,-6),H(194,73),H(158,115));
            jaw.To(H(132,147),H(96,153),H(53,153));
            jaw.To(H(-28,153),H(-118,147),H(-161,109));
            jaw.To(H(-204,70),H(-199,-3),edgeL);
            for(int i=1;i<80;i++)c.Points[40+i]=jaw.Points[i];
        }
        // Keep the existing point topology for ear ink, fur and folded poses.
        float fit=1-Math.Clamp(raised+down+pose.Reach+pose.Dizzy+pose.Peek,0,1);
        float turn=Math.Clamp(side,0,1);
        float prone=pose.Has("pull")||pose.Has("catch")?0:down;
        bool roundCheeks=look.RoundFace&&pose.Fur<=.25f;
        if(roundCheeks)CoffeeCheeks(c.Points,prone);
        else if(fit>0)
        {
            const float extra=0;
            float front=202-3*turn+extra, back=-202+5*turn-extra;
            float baseY=152+4*turn+extra*.55f;
            float center=31*turn;
            if(pose.TurningJoy)
            {
                // The far cheek recedes, while the chin follows the muzzle.
                front-=11*Math.Max(0,yaw);
                back+=11*Math.Max(0,-yaw);
                center+=25*yaw;
            }
            var jaw=new Contour(edgeR);
            // Vertical cheek tangents, then a broad, nearly horizontal chin.
            jaw.To(H(184, -55),H(front,-12),H(front,36),11);
            jaw.To(H(front,81),H(179+extra,109),H(139,128),9);
            jaw.To(H(99-extra,147),H(center+43,baseY),H(center,baseY));
            jaw.To(H(center-64,baseY),H(-98,151+5*turn+extra),H(-139,130+3*turn));
            jaw.To(H(-180,109+turn-extra),H(back,80),H(back,36),9);
            jaw.To(H(back,-9),H(-182,-61),edgeL,11);
            for(int k=1;k<80;k++)
            {
                c.Points[40+k]=Mix(c.Points[40+k],jaw.Points[k],fit);
            }
        }
        if(prone>0)
        {
            var jaw=new Contour(edgeR);
            jaw.To(H(213,3),H(241,146),H(139,149));
            jaw.To(H(102,150),H(58,150),H(0,150));
            jaw.To(H(-61,150),H(-110,150),H(-153,150));
            jaw.To(H(-205,110),H(-209,-3),edgeL);
            float contact=(roundCheeks?.55f:1)*prone*(pose.IsProneNap?1:1-.66f*pose.RestAmount);
            for(int k=1;k<80;k++)c.Points[40+k]=Mix(c.Points[40+k],jaw.Points[k],contact);
        }
        if(pose.Reclining)
        {
            // Compress the weight-bearing cheek against a horizontal floor.
            for(int k=40;k<120;k++)
            {
                var v=c.Points[k];
                if(v.Y>959)v.Y=959+25*MathF.Tanh((v.Y-959)/25);
                c.Points[k]=v;
            }
        }
        // Carry the chin with the muzzle on every cheek profile, including
        // ledge poses. Ease the offset to zero at both ear roots.
        if(pose.HeadPitch!=0)
        {
            for(int k=41;k<120;k++)
            {
                float u=(k-80)/40f;
                float weight=(1-u*u)*(1-u*u);
                var delta=new Vector2(26*yaw,-11*pose.HeadPitch)*weight;
                c.Points[k]=P(V(c.Points[k])+Vector2.TransformNormal(delta,bones[5]));
            }
        }
        if(pose.Fur<=.25f)
        {
            if(look.CheekFur=="trailblazer")ShapedCheeks(c.Points,[0,1,5,25,13,1,16,9,4,1,0,0]);
            else if(look.CheekFur=="wolf")ShapedCheeks(c.Points,[0,4,20,15,1,4,16,11,0,6,4,0]);
            // Two low cheek corners, without the whisker strokes of the wolf face.
            else if(look.CheekFur=="robin")ShapedCheeks(c.Points,[0,4,18,8,0,3,22,13,5,1,0,0]);
            else if(look.CheekFur=="ranger")ShapedCheeks(c.Points,[0,3,26,13,0,7,22,11,1,8,3,0]);
            else if(look.CheekFur=="mint")ShapedCheeks(c.Points,[0,0,0,3,22,16,1,19,15,7,2,0]);
        }
        Coat(c.Points,5);
        if((look.DarkEars||look.LightEars)&&!look.JadeEars)NuomiEars(c.Points);
        using var fine=Stroke(Detail,7.3f);
        using var thin=Stroke(Black,8);
        if(pose.Fur>.25f)
        {
            if(pose.Mode=="生气")
            {
                Tufts(c.Points,0,20,pose.Fur*.65f);
                Trace(c.Points,line,20,40);
                Tufts(c.Points,40,65,pose.Fur);
                Tufts(c.Points,94,120,pose.Fur);
                Trace(c.Points,line,120,140);
            }
            else
            {
                Bristle(c.Points,0,65,pose.Fur);
                Bristle(c.Points,94,140,pose.Fur);
            }
        }
        else
        {
        if(pose.Peek>.99f)
        {
            Trace(c.Points,line,0,58);Dot(c.Points[59],4);
            Trace(c.Points,line,60,91);
            Trace(c.Points,fine,96,113);Dot(c.Points[115],4);
        }
        else if(prone>.99f)
        {
            Trace(c.Points,line,0,99);
            if(!pose.IsProneNap&&pose.RestAmount>.9f)Trace(c.Points,fine,99,111);
            Trace(c.Points,fine,111,117);
        }
        else if(fit<=0)
        {
            Trace(c.Points,line,0,39);
            Trace(c.Points,line,39,57);Dot(c.Points[58],4.5f);
            Trace(c.Points,line,59,61);
            Trace(c.Points,fine,61,72);
            if(raised+down+pose.Dizzy>.01f)
            {
                using var bridge=Stroke(Fade(Detail,raised+down+pose.Dizzy),9);
                Trace(c.Points,bridge,72,87);
            }
            Trace(c.Points,fine,87,99);Dot(c.Points[85],3.8f);
            Trace(c.Points,line,99,101);Dot(c.Points[102],4.5f);
            Trace(c.Points,side>.5f?fine:line,103,117);
        }
        else
        {
            Trace(c.Points,line,0,39);
            // Shift the open stroke towards the chest as the head turns.
            float profile=fit*turn;
            using var jawInk=Stroke(Detail,7.3f+2.9f*profile);
            Trace(c.Points,line,39,60);
            float end=72+13*profile,start=87+fit*2+7*profile;
            PointF OnJaw(float t)=>Mix(c.Points[(int)t],c.Points[(int)t+1],t-(int)t);
            Trace(c.Points,jawInk,60,(int)end);
            g.DrawLine(jawInk,c.Points[(int)end],OnJaw(end));
            if(raised+down+pose.Dizzy>.01f)
            {
                using var bridge=Stroke(Fade(Detail,raised+down+pose.Dizzy),9);
                Trace(c.Points,bridge,72,87);
            }
            int first=(int)MathF.Ceiling(start);
            g.DrawLine(jawInk,OnJaw(start),c.Points[first]);
            Trace(c.Points,jawInk,first,117);
        }
        Dot(c.Points[118],4.5f);Dot(c.Points[119],4.1f);
        Trace(c.Points,line,120,140);
        if((look.InnerEar is "plain" or "trailblazer")&&(pose.Fur<.9f||pose.Mode=="生气"))
        {
            g.DrawBezier(fine,E(6,8,-25,1),E(6,13,-20,1),E(6,18,-9,1),E(6,20,1,1));
            g.DrawBezier(fine,E(7,-20,0,1),E(7,-18,-7,1),E(7,-17,-14,1),E(7,-11,-21,1));
        }
        if(raised>.25f||side>.3f)
        {
            int j=raised>side?39:118;
            var a=c.Points[j];
            g.DrawLine(thin,OffsetRoot(a,-6,0),OffsetRoot(a,4,-1));
        }
        }
        if(look.TrailScarf&&pose.RestAmount<.62f)TrailScarf(c.Points);
        if(look.WolfLock||look.Whiskers=="wolf"||look.Visor)WolfAccessories();
        if(look.Whiskers=="coffee"||look.Shades)CoffeeAccessories();
        if(look.EarTag)EarTag(edgeR,bones[7]);
        if(look.CrownHorns)CrownHorns();
        else if(look.DragonHorns)DragonHorns();
        if(look.CloudEarring)CloudEarring();
        if(look.FireflyClip)FireflyClip();
        if(look.RubyDrop)RubyDrop();
        if(look.SilkHat)SilkHat();
        else if(look.RangerHat)RangerHat();
        if(look.MoonHook)MoonHook();
        if(look.NightFlower)NightFlower();
        if(look.IceFlower)IceFlower();
        if(look.JadeCurl&&!look.SilkHat&&!look.RangerHat)JadeCurl();
        if(look.Whiskers=="caramel")CaramelWhiskers(c.Points);
        if(pose.RestAmount<.62f&&look.TravelerPendant)TravelerCharm(c.Points);
        else if(pose.RestAmount<.62f&&look.PetalCollar)PetalCollar(c.Points);
        else if(pose.RestAmount<.62f&&look.CrescentCollar)CrescentCollar(c.Points);
        else if(pose.RestAmount<.62f&&look.StarCape)StarCape(c.Points);
        else if(pose.RestAmount<.62f&&look.StarCollar)StarCollar(c.Points);
        else if(pose.RestAmount<.62f&&look.TasselCollar)TasselCollar(c.Points);
        else if(pose.RestAmount<.62f&&(look.Bow||look.GoldRibbon))
        {
            var state=ProtectPaws();
            if(look.GoldRibbon)GoldRibbon(c.Points);else Bow(c.Points);
            g.Restore(state);
        }
        if(look.Blush||look.Mole)YuanFace(c.Points);
        if(pose.RestAmount<.62f&&look.Bell)
        {
            var protection=ProtectPaws();YuanBell(c.Points);g.Restore(protection);
        }
        for(int j=8;j<=9;j++)Eye(j);
        if(look.StarPatch)StarPatch(c.Points);
        bool noRestingMouth=look.MouthStyle=="hidden";
        if(pose.Yawn>.02f){YawningMouth();return;}
        if(pose.Cry>.025f&&!pose.Has("feed")&&!pose.Has("catch"))
        {
            var center=At(10,0,-10);
            var oval=Box(center,28+13*pose.Cry,5+43*pose.Cry);
            using var throat=new SolidBrush(Color.FromArgb(99,45,61));
            using var tongue=new SolidBrush(Color.FromArgb(255,143,150));
            g.FillEllipse(throat,oval);
            g.FillEllipse(tongue,Box(Offset(center,0,oval.Height*.23f),oval.Width*.32f,oval.Height*.17f));
            g.DrawEllipse(fine,oval);
            return;
        }
        if(pose.Has("outing")&&look.OutingMouth!="auto")
        {
            if(look.OutingMouth=="angle")
                g.DrawLines(fine,new[]{At(10,-12,0),At(10,0,-15),At(10,12,0)});
            else if(look.OutingMouth=="triangle")
            {
                using var smile=new SolidBrush(look.Mouth);
                var mouth=new[]{At(10,-22,-10),At(10,22,-10),At(10,0,21)};
                g.FillPolygon(smile,mouth);g.DrawPolygon(fine,mouth);
            }
            else
            {
                g.DrawBezier(fine,At(10,-29,-6),At(10,-27,14),At(10,-3,12),At(10,0,-3));
                g.DrawBezier(fine,At(10,0,-3),At(10,4,12),At(10,26,12),At(10,29,-6));
            }
            return;
        }
        if(look.Food=="薄荷猫"&&pose.SwallowStep is >=1 and <=3&&!pose.Has("feed")&&!pose.Has("joy"))
        {
            DrinkPotion(P(Mount("嘴巴").Translation),1,true);
            return;
        }
        if(look.MouthStyle=="smile"&&pose.Mouth<=.01f&&!pose.Has("feed"))
        {
            g.DrawBezier(thin,At(10,-22,-3),At(10,-19,6),At(10,-8,6),At(10,0,-2));
            g.DrawBezier(thin,At(10,0,-2),At(10,8,6),At(10,19,6),At(10,22,-3));
        }
        if(look.MilkTea)
        {
            // Keep the straw at the jaw through the two alternating swallow
            // keys. During a blend the feed layer may already own the cup.
            if(!pose.Has("feed")&&!pose.Has("joy")&&(pose.MealArt!=null||Math.Abs(pose.Chew)>.01f))
            {
                SipTea(P(Mount("嘴巴").Translation),1,false);
                return;
            }
            if(pose.Has("feed"))return;
        }
        // Keep the bite anchor and chewing animation independent of the resting mouth.
        if(noRestingMouth&&!pose.Has("feed")&&Math.Abs(pose.Chew)<.01f)return;
        if(pose.Mouth>.01f&&!pose.Has("catch"))
        {
            var m=pose.Mouth;
            // Scale both lips and the tooth about the same bite point.
            PointF Mouth(float x,float y)=>MouthPoint(x,y);
            if(m<.2f||Math.Abs(pose.Chew)>.5f)
            {
                // Alternate the full cheek and the short crease at the lip.
                float beat=pose.Chew;
                PointF Lip(float x,float y)=>Mouth(x,y-10);
                g.DrawBezier(thin,Lip(-35,0),Lip(-19,11+12*beat),Lip(13,11-12*beat),Lip(35,3*beat));
                g.DrawBezier(thin,Lip(-43,-10),Lip(-36,-6),Lip(-33,5),Lip(-36,15+5*beat));
                return;
            }
            using var mouth=new GraphicsPath();
            LowerLip(mouth);
            mouth.AddBezier(Mouth(46,-12),Mouth(20,-13),Mouth(-16,-13),Mouth(-43,-10));
            using var inside=new SolidBrush(look.Mouth);
            g.FillPath(inside,mouth);
            if(m>.45f&&look.Mouth.ToArgb()!=Color.White.ToArgb())
            {
                using var fang=new GraphicsPath();
                fang.AddBezier(Mouth(-20,-10),Mouth(-19,0),Mouth(-25,4),Mouth(-34,4));
                fang.AddLine(Mouth(-34,4),Mouth(-42,-10));
                g.FillPath(Brushes.White,fang);
            }
            g.DrawPath(line,mouth);
            if(m>.45f)g.DrawBezier(thin,Mouth(-20,-10),Mouth(-19,0),Mouth(-25,4),Mouth(-34,4));
        }
    }

    private PointF MouthPoint(float x,float y)
    {
        float gaze=Math.Clamp(pose.Gaze,0,1);
        return At(10,x*(1-.27f*gaze),y*(1-.42f*gaze));
    }

    private void LowerLip(GraphicsPath path)=>path.AddBezier(MouthPoint(-43,-10),
        MouthPoint(-29,49*pose.Mouth),MouthPoint(18,59*pose.Mouth),MouthPoint(46,-12));

    private bool SplitIris=>look.SplitIris&&look.EyeStyle is not ("coffee" or "firefly");

    private void Eye(int j)
    {
        bool danEyes=look.EyeStyle is "nuomi" or "yue";
        bool accent=danEyes&&(j==9||look.EyeStyle=="yue");
        var state=g.Save();
        using Brush iris=SplitIris?new SolidBrush(look.IrisTop):look.Gradient
            ?new LinearGradientBrush(new PointF(0,-80),new PointF(0,80),look.IrisTop,look.Iris)
            :new SolidBrush(look.Iris);

        using var pupilInk=new SolidBrush(look.Pupil);
        var m=bones[j];
        using var transform=new Matrix(m.M11,m.M12,m.M21,m.M22,m.M31,m.M32);
        g.MultiplyTransform(transform,MatrixOrder.Prepend);
        if(look.EyeStyle is "stelle" or "caelus")g.TranslateTransform(j==8?-11:11,0);
        if(look.EyeStyle=="song")g.TranslateTransform(j==8?-6:6,0);
        // The skull already rotates both lids. Only an open eye needs perspective.
        // Keep closed lids and graphic expressions in the same local plane.
        if(geometry!=null)
        {
            using var eyeTransform=g.Transform;
            geometry(j-10,eyeTransform.Elements,126,144);
        }
        // Keep the eye's editor handle but hide even oversized expressions under the patch.
        if(j==9&&look.StarPatch){g.Restore(state);return;}
        var settings=pose.Eyes?.ForJoint(j);
        var style=Expression(j,settings);
        float open=OpenAmount(style,settings);
        if(settings!=null)
        {
            g.ScaleTransform(settings.Width,settings.Height);
            g.RotateTransform((j==8?-1:1)*settings.Tilt);
        }
        if(PaintExpression(j,style,accent,ref open)){g.Restore(state);return;}
        float far=pose.TurningFace?Math.Max(0,(j==8?-1:1)*pose.Yaw):0;
        g.ScaleTransform(1-(look.EyeStyle is "wolf" or "snow" ? .03f : .04f)*far,1);
        using var glint=new SolidBrush(look.Glint);
        {
            // A heavy upper lid masks a full iris. Flattening the whole
            // eye here would turn its highlights into horizontal streaks.
            bool tired=pose.RestStyle=="flop"&&style=="auto";
            var underLid=tired?g.Save():null;
            float lidY=-36*open;
            if(tired)
            {
                g.SetClip(new RectangleF(-100,lidY,200,140),CombineMode.Intersect);
                g.TranslateTransform(0,lidY-8);
                open=Math.Min(1,2.1f*open);
            }
            if(look.EyeStyle is "stelle" or "caelus")TrailEye(j,open,style,iris,pupilInk);
            else if(look.EyeStyle=="ring")RingEye(open);
            else if(look.EyeStyle is "amber" or "indigo" or "storybook")TravelerEye(j,open,style,iris,pupilInk);
            else if(look.EyeStyle=="marchStar")MarchEye(j,open,style);
            else if(look.EyeStyle=="crimson")CrimsonEye(j,open,style);
            else if(look.EyeStyle=="ranger")RangerEye(j,open,style);
            else if(look.EyeStyle=="song")SongEye(j,open,style);
            else if(look.EyeStyle=="bicolor")BicolorEye(j,open,style);
            else if(look.EyeStyle=="firefly")FireflyEye(j,open,style);
            else if(look.EyeStyle=="coffee")CoffeeEye(j,open,iris,pupilInk);
            else if(look.EyeStyle=="wolf")WolfEye(j,open);
            else
            {
                float h=67*open;
                using var ring=new GraphicsPath();
                if(pose.Has("outing")&&look.EyeStyle is not ("nuomi" or "yue"))
                {
                    // The sloping lid travels with each eye in the diving pose.
                    int sign=j==8?1:-1;
                    ring.AddBezier(-54,1,-54,-18,-53,-32-17*sign,-47,-32-17*sign);
                    ring.AddBezier(-47,-32-17*sign,-11,-27,15,-22,47,-32+17*sign);
                    ring.AddBezier(47,-32+17*sign,53,-32+17*sign,54,-18,54,0);
                }
                else
                {
                    ring.AddBezier(-54,1,-54,-h*.57f,-32,-h,1,-h);
                    ring.AddBezier(1,-h,33,-h,54,-h*.57f,54,0);
                }
                ring.AddBezier(54,0,54,h*.58f,31,h+1,0,h);
                ring.AddBezier(0,h,-31,h,-54,h*.56f,-54,1);
                if(accent)EyeAccent(j,new(54,0),new(54,h*.58f),new(31,h+1),new(0,h),
                    12+21*open,24+5*open);
                g.FillPath(iris,ring);
                if(SplitIris)
                {
                    // The gold disc rises behind the pupil and squashes with the eyelids.
                    var clip=g.Save();
                    g.SetClip(ring,CombineMode.Intersect);
                    using var gold=new SolidBrush(look.Iris);
                    g.FillEllipse(gold,-42,20*open,84,84*open);
                    g.Restore(clip);
                }
                using var eyeBorder=Stroke(look.EyeLine,line.Width);
                g.DrawPath(eyeBorder,ring);
                float pupil=(danEyes?41:SplitIris?39:look.Gradient?41:34)+pose.Hang*5+pose.Gaze*4;
                float x=17*pose.Gaze+(j==8?12:-12)*pose.Hang;
                float y=-12*pose.Gaze-8*pose.Hang;
                g.SetClip(ring,CombineMode.Intersect);
                pupil*=settings?.Pupil??1;
                x+=(settings?.X??0)+(style switch{"left"=>-24,"right"=>24,_=>0});
                y+=(settings?.Y??0)+(style switch{"up"=>-26,"down"=>26,_=>0});
                if(danEyes)
                {
                    float ry=(52+pose.Hang*7+pose.Gaze*6)*(settings?.Pupil??1);
                    g.FillEllipse(pupilInk,x-pupil,(y-ry)*open,pupil*2,2*ry*open);
                    g.FillEllipse(glint,x+5,(y-31)*open,21*(settings?.Shine??1),21*open*(settings?.Shine??1));
                }
                else
                {
                    float top=y-(42+pose.Hang*10+pose.Gaze*10)*(settings?.Pupil??1);
                    g.FillEllipse(pupilInk,x-pupil,top*open,pupil*2,(85+pose.Hang*20+pose.Gaze*20)*open*(settings?.Pupil??1));
                    if(look.EyeStyle=="snow")
                        g.FillEllipse(glint,x-13,(top+2)*open,26*(settings?.Shine??1),27*open*(settings?.Shine??1));
                }
            }
            if(underLid!=null)
            {
                g.Restore(underLid);
                using var rim=Stroke(look.EyeLine,11);
                g.DrawLine(rim,-54,lidY,54,lidY);
            }
        }
        g.Restore(state);
    }

    private void Overlay(bool tailOnly=false)
    {
        using var link=Stroke(Color.FromArgb(220,0,145,192),6);
        using var dot=new SolidBrush(Color.FromArgb(255,101,48));
        int count=pose.Peek>.99f?17:bones.Length;
        if(tailOnly)
        {
            if(pose.Peek>0)return;
            for(int j=23;j<=29;j++)
            {
                if(j>23)g.DrawLine(link,At(j-1),At(j));
                g.FillEllipse(dot,Box(At(j),8,8));
            }
            return;
        }
        for(int i=2;i<count;i++)g.DrawLine(link,At(CatPose.Parent(i)),At(i));
        // The world anchor can lie outside the skin. Mark it separately.
        using var anchor=Stroke(Color.DimGray,4);
        g.DrawLine(anchor,B(0,-12,0),B(0,12,0));
        g.DrawLine(anchor,B(0,0,-12),B(0,0,12));
        for(int i=1;i<count;i++)
        {
            g.FillEllipse(dot,Box(At(i),9,9));
            g.DrawEllipse(Pens.White,Box(At(i),9,9));
        }
    }
}
