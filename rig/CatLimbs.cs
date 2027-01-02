using System.Drawing;
using System.Numerics;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    private float Air=>Math.Clamp((pose.Reach-.3f)/.7f,0,1);

    // Deform the same closed body contour. Both cages start at the spine and
    // follow the leading paw, abdomen and hindquarters in clockwise order.
    private static void Fit(List<PointF> points,Contour target,float weight)
    {
        for(int i=0;i<points.Count;i++)
        {
            float t=i*(target.Points.Count-1f)/(points.Count-1);
            int j=Math.Min((int)t,target.Points.Count-2);
            points[i]=Mix(points[i],Mix(target.Points[j],target.Points[j+1],t-j),weight);
        }
    }

    // The projected pads are part of the silhouette. A single point at the
    // toe joins curves with different tangents, without a circular end cap.
    private void LandingBody(float t)
    {
        PointF F(int j,float x,float y)=>B(j,x*paw,y*paw);
        // The far hock disappears behind the belly as weight settles.
        using var far=new GraphicsPath();
        far.AddBezier(F(22,-61,-77),F(22,-45,6),F(22,25,57),F(22,32,25));
        far.AddBezier(F(22,32,25),F(22,39,-4),F(22,29,-54),F(22,18,-82));
        g.FillPath(fur,far);
        if(look.TintedPaws)MintTip(far,F(22,0,12));
        g.DrawPath(line,far);
        var back=B(2,0,-178+36*t);
        var c=new Contour(back);
        var toe=F(16,0,29);
        c.To(B(2,142,-188+36*t),B(3,183,-81),F(16,36,-36));
        c.To(F(16,42,6),F(16,29,34),toe);
        var notch=Mix(F(16,-42,-17+27*t),F(13,35,-17+27*t),.5f);
        c.To(F(16,-20,28),OffsetRoot(notch,14,0),notch);
        c.To(OffsetRoot(notch,-17,0),F(13,31,33),F(13,0,29));
        c.To(F(13,-22,28),F(13,-40,7+20*t),F(13,-52,-9+23*t));
        c.To(F(13,-84,-13+34*t),F(19,95,-17+36*t),F(19,44,-22+42*t));
        c.To(F(19,43,19),F(19,23,31),F(19,-1,29));
        c.To(F(19,-45,25),B(1,-154,114),B(1,-132,13));
        c.To(B(1,-125,-126+39*t),B(2,-131,-185+36*t),back);
        Coat(c.Points,2);
        // An open crease leads into the toe. The closed wrap mask must
        // never be stroked, or the landing paw becomes a complete ring.
        PointF Finger(float x,float y)=>F(13,x,y);
        var save=g.Save();
        using var body=new GraphicsPath();
        body.AddPolygon(c.Points.ToArray());
        g.SetClip(body,CombineMode.Intersect);
        if(look.WrapPaw||look.GoldGuard)
        {
            using var sole=new GraphicsPath();
            sole.AddBezier(Finger(-49,14),Finger(-48,-8),Finger(-29,-34),Finger(5,-35));
            sole.AddBezier(Finger(5,-35),Finger(25,-33),Finger(41,-15),Finger(43,10));
            sole.AddBezier(Finger(43,10),Finger(29,34),Finger(-25,37),Finger(-49,14));
            if(look.GoldGuard)GoldGuard(sole,Finger,1,-7);else Wrap(sole,Finger,1);
        }
        using var edge=Stroke(Fade(look.Line,t),8);
        g.DrawBezier(edge,Finger(-49,14),Finger(-48,-8),Finger(-29,-34),Finger(-5,-35));
        g.Restore(save);
        Trace(c.Points,line,0,c.Points.Count-1);
    }

    private Contour StrideBody()
    {
        PointF Toe(int j,float x,float y)=>B(j,x*paw,y*paw);
        var far=Toe(16,0,29);
        var fore=Toe(13,0,29);
        var rear=Toe(19,0,29);
        var frontNotch=Mix(Toe(16,-34,-11),Toe(13,40,-11),.5f);
        var back= B(2,0,-177);
        var edge=new Contour(back);
        edge.To(B(2,141,-188),B(3,174,-115),B(3,174,68));
        edge.To(B(3,173,102),Toe(16,29,26),far);
        edge.To(Toe(16,-25,30),OffsetRoot(frontNotch,24,1),frontNotch,9);
        edge.To(OffsetRoot(frontNotch,-23,0),Toe(13,25,30),fore,10);
        edge.To(Toe(13,-19,29),Toe(13,-37,11),Toe(13,-43,-13),9);
        float push=Math.Clamp((pose.Joint(18).X+pose.Joint(19).X-12)*(-1f/85),0,1);
        var hock=Toe(19,39+39*push,-22+11*push);
        edge.To(B(3,-65,163),B(1,45,168),hock,22);
        edge.To(Toe(19,34+35*push,6),Toe(19,22,28-3*push),rear,10);
        edge.To(Toe(19,-34+4*push,32-4*push),B(1,-143,137),B(1,-130,40));
        edge.To(B(1,-135,-82),B(2,-150,-176),back);
        return edge;
    }

    // The haunch rounds out behind the head, while the extended hind foot
    // forms part of the outside silhouette. Match the body cage sample count.
    private Contour CarryBody()
    {
        PointF Foot(float x,float y)=>B(19,x*paw,y*paw);
        float kick=Math.Clamp((At(22).Y-At(19).Y)/75,0,1);
        var top=B(3,0,-118);
        var c=new Contour(top);
        c.To(B(3,148,-126),B(1,177,-121),B(1,174,-4),20);
        c.To(B(1,173,66),B(1,143,113),B(1,79,117),20);
        c.To(B(1,32,124),B(22,12,67),B(22,-42,64),24);
        c.To(B(22,-100,61),Foot(76,68+53*kick),Foot(-12,41),36);
        c.To(Foot(-68,14),Foot(-55,-62),Foot(4,-43),14);
        c.To(Foot(15,-42),Foot(23,-40),Foot(33,-35),6);
        c.To(B(3,-116,-14),B(3,-134,-106),top,20);
        return c;
    }

    private PointF PullNotch=>Mix(B(13,48,-8),B(16,-48,-8),.5f);

    private Contour PullBody(bool kick)
    {
        if(kick)
        {
            var top=B(3,-30,-86);
            var c=new Contour(top);
            c.To(B(3,104,-68),B(22,-78,-52),B(22,-4,-17));
            c.To(B(22,43,-40),B(22,61,-20),B(22,33,13));
            c.To(B(22,2,44),B(1,183,101),B(1,65,99));
            c.To(B(1,-49,140),B(1,-143,104),B(1,-156,13));
            c.To(B(1,-178,-23),B(3,-135,-103),top);
            return c;
        }
        // Keep the abdomen above both trailing toes. The two front paws
        // share one notch and the far hock returns to the belly independently.
        var back=B(1,30,-159);
        var outline=new Contour(back);
        var notch=PullNotch;
        outline.To(B(1,170,-183),B(3,184,-88),B(16,46,-37));
        outline.To(B(16,51,40),B(16,-29,53),notch);
        outline.To(B(13,27,46),B(13,-36,47),B(13,-49,-13));
        outline.To(B(13,-66,-10),B(22,60,-10),B(22,40,-13));
        outline.To(B(22,37,33),B(22,12,39),B(22,-35,-6));
        outline.To(B(19,32,42),B(19,-18,54),B(19,-30,-108));
        outline.To(B(1,-142,-46),B(1,-86,-137),back);
        return outline;
    }

    // The chin and paws stay down. The spine draws the belly up slightly
    // between the two contact patches as the pelvis slides forward.
    private Contour ProneBody()
    {
        var back=B(2,0,-103);
        var c=new Contour(back);
        c.To(B(2,112,-107),B(3,124,-58),B(16,163,-54));
        c.To(B(16,191,17),B(16,147,31),B(13,25,29));
        var belly=B(2,-60,191);
        belly.Y=Math.Min(belly.Y,B(13,0,29).Y);
        c.To(B(13,-32,29),belly,B(19,35,25),40);
        c.To(B(19,-54,27),B(19,-27,-12),B(18,-15,0));
        c.To(B(1,-127,9),B(1,-115,-56),B(1,-77,-96));
        c.To(B(1,-45,-143),B(2,-71,-103),back);
        return c;
    }

    private Contour AirBody()
    {
        var top=B(2,-10,-135);
        var c=new Contour(top);
        c.To(B(2,98,-142),B(3,103,-80),B(16,35,-47));
        c.To(B(16,79,18),B(16,45,50),B(13,-2,39));
        c.To(B(13,-71,63),B(1,79,129),B(1,36,118),40);
        c.To(B(19,84,42),B(19,-86,61),B(19,-4,-46));
        c.To(B(1,-157,18),B(1,-126,-57),B(1,-85,-95));
        c.To(B(1,-42,-130),B(2,-80,-136),top);
        return c;
    }

    private Contour Coil()
    {
        // A circular outside arc in root space is invariant under rotation.
        // The inside edge follows the knee and the tucked forepaw.
        PointF R(float x,float y)=>B(0,x,y);
        var start=R(117,-258);
        var c=new Contour(start);
        c.To(R(254,-248),R(342,-142),R(342,0));
        c.To(R(342,189),R(189,342),R(0,342));
        c.To(R(-155,342),R(-296,238),R(-333,88));
        c.To(R(-298,87),R(-278,69),B(19,-75,12));
        c.To(B(19,-68,-37),B(19,-22,-116),B(19,28,-110));
        c.To(B(22,-21,-116),B(13,-100,96),B(13,-69,-11));
        c.To(R(33,-110),R(59,-213),start);
        return c;
    }

    private void Bristle(List<PointF> p,int from,int to,float amount)
    {
        if(pose.Mode=="炸毛")
        {
            Tufts(p,from,to,amount);
            return;
        }
        float next=4;
        int strand=from;
        using var hair=Stroke(look.Line,look.Stroke*1.06f);
        for(int i=from;i<to;i++)
        {
            Vector2 start=V(p[i]),span=V(p[i+1])-start;
            float length=span.Length();
            if(length<.01f)continue;
            var along=span/length;
            var normal=new Vector2(along.Y,-along.X);
            while(next<=length)
            {
                var root=start+along*next;
                float size=amount*(20+8*MathF.Sin(2.4f*strand)+3*MathF.Cos(1.17f*strand));
                strand++;
                g.DrawLine(hair,P(root-normal*5),P(root+normal*size+along*(2*MathF.Cos(i))));
                next+=26+2*MathF.Sin(i*1.82f);
            }
            next-=length;
        }
    }

    private void TailWrap(List<PointF> a,List<PointF> b,int begin,PointF[] shell)
    {
        if(begin>=56)return;
        var state=g.Save();
        using var skin=new GraphicsPath();
        skin.AddPolygon(shell);
        g.SetClip(skin,CombineMode.Intersect);
        using var cloth=new SolidBrush(look.Wrap);
        using var seam=Stroke(look.WrapSeam(true),6);
        PointF Edge(List<PointF> side,int i)=>side[Math.Clamp(i-begin,0,side.Count-1)];
        for(int i=39;i<=49;i+=5)
        {
            var start=Edge(a,i+2);
            var end=Edge(b,i-2);
            var bend=V(Edge(a,i+6))-V(Edge(a,i));
            using var tape=new GraphicsPath();
            tape.AddBezier(start,P(V(start)+bend*.33f),P(V(end)+bend*.56f),end);
            tape.AddLine(end,Edge(b,i+5));
            tape.AddBezier(Edge(b,i+5),P(V(Edge(b,i+5))+bend*.56f),P(V(Edge(a,i+9))+bend*.33f),Edge(a,i+9));
            tape.CloseFigure();
            g.FillPath(cloth,tape);
            g.DrawBezier(seam,start,P(V(start)+bend*.33f),P(V(end)+bend*.56f),end);
        }
        g.Restore(state);
    }

    // The local paw angle controls foreshortening independently of the gait.
    private void Pads(int joint,GraphicsPath skin,float radius,float opacity)
    {
        if(!look.Pads)return;
        float face=Math.Clamp(MathF.Sin(pose.Joint(joint).Z*MathF.PI/180),0,1);
        if(face<.03f)return;
        var state=g.Save();
        g.SetClip(skin,CombineMode.Intersect);
        using var pad=new SolidBrush(Fade(look.Pad,opacity));
        PointF Center(float x,float y)=>PawPoint(joint,x*face,y);
        g.FillEllipse(pad,Box(Center(0,12),17*radius*face,12*radius));
        for(int i=-1;i<=1;i++)
            g.FillEllipse(pad,Box(Center(21*i,-15+7*i*i),6.5f*radius*face,8*radius));
        g.Restore(state);
    }

    // Use the same endpoint for the silhouette, markings and toe creases.
    // Read the forepaw's forward travel in its own shoulder space.
    // On extension the opposite hind paw pushes back and both toes point.
    private float PushOff=>Math.Clamp((pose.Joint(12).X+pose.Joint(13).X-63)/43,0,1)
        *Math.Clamp(pose.Side-pose.Flat,0,1)*(1-Air);
    private PointF PawPoint(int j,float x=0,float y=0)
    {
        if(pose.Procedural)return B(j,x*paw,y*paw);
        float swing=Math.Clamp(-pose.Joint(0).Z/11f,-1,1)*pose.Hang;
        float reach=(j==19?Math.Min(0,swing):j==22?-Math.Max(0,swing):0);
        float gait=Math.Clamp(pose.Side-pose.Flat,0,1)*(1-Air);
        float dx=j switch{19=>-16*PushOff,13=>-9*gait,16=>6*gait,_=>0};
        float dy=j switch{22=>13*gait,16=>7*gait,19=>-4*PushOff,_=>0};
        return B(j,x*paw+reach*(j==19?19:-19)+dx,y*paw+reach*32+dy);
    }

    private GraphicsPath LimbSkin()
    {
        var skin=new GraphicsPath(FillMode.Winding);
        foreach(int j in new[]{22,16,19,13})
        {
            bool rear=j>=19,near=j==19||j==13;
            float visible=Math.Clamp(pose.Side-pose.Flat+pose.Hang,0,1);
            if(pose.Procedural)
            {
                // The far hind paw passes behind the near one during push-off.
                visible=j==22?Math.Clamp(pose.Side*1.5f,0,1)*(1-pose.Hang):0;
            }
            visible*=pose.Flat>0&&pose.Reach>0?0:1-Air;
            if(visible<.015f)continue;
            var root=At(j-2);
            if(pose.Procedural)
            {
                // Rounded soles turn away into a pointed silhouette. Keep
                // the width independent of knee sampling and stride length.
                float sideView=j==22?pose.Side:0;
                float size=(near?1:.83f)*paw*Math.Min(1,visible*2);
                var toe=Mix(root,PawPoint(j),Math.Min(1,visible*1.65f));
                float radius=(43-9*sideView)*size;
                float depth=(37-6*sideView)*size;
                float direction=.15f*sideView;
                float taper=1-.88f*sideView;
                PointF F(float x,float y)=>OffsetRoot(toe,x*radius+direction*size*17,y*depth);
                PointF Kink(float x)=>OffsetRoot(At(j-1),x*size,-12);
                var edge=new Contour(OffsetRoot(root,-46*size,0));
                edge.To(Kink(-49),F(-1,-.94f),F(-1,0),12);
                edge.To(F(-1,.52f),F(-taper+direction*.18f,1.02f),F(direction*.54f,1),10);
                edge.To(F(taper+direction*.18f,1.02f),F(1,.65f),F(1,0),10);
                edge.To(F(1,-.96f),Kink(49),OffsetRoot(root,46*size,0),12);
                skin.AddPolygon(edge.Points.ToArray());
                continue;
            }
            var knee=At(j-1);
            var end=Mix(root,PawPoint(j),Math.Min(1,visible*1.55f));
            // Taper from the shoulder/hip to the wrist. Each side bends
            // through its own control point so the sole can flatten in stance.
            float flight=rear?Air:0;
            float stride=(pose.Side-pose.Flat)*(1-Air);
            float width=((near?43:32)+(rear?3:0)+pose.Hang*5)*paw;
            float h=((near?38:26)-(j==22?7:0))*paw;
            float scale=Math.Min(1,visible*2);
            float lean=j switch
            {
                19=>-21*PushOff+6*stride,
                13=>16*PushOff-5*stride,
                16=>12*stride-21*PushOff,
                _=>-9*stride
            };
            float point=Math.Clamp((j==19||j==13?PushOff:0)+flight,0,1);
            width*=1-.20f*point;
            PointF R(float x,float y)=>OffsetRoot(root,x*scale,y*scale);
            PointF K(float x,float y)=>OffsetRoot(knee,x*scale,y*scale);
            PointF T(float x,float y)=>OffsetRoot(end,x*scale,y*scale);
            float outer=width*(1-.20f*flight);
            float inner=width*(1+.66f*flight);
            var start=R(-56,-8);
            var limb=new Contour(start);
            limb.To(K(-60-8*flight,-40),T(-outer+lean,-34),T(-outer+lean,5),12);
            limb.To(T(-outer+lean,h*.65f),T(-width*.4f+lean,h+4),T(lean,h),10);
            limb.To(T(width*.48f+lean,h-3),T(inner+lean,17),T(inner+lean,-3),10);
            limb.To(K(49+36*flight,10),K(58,-34),R(56,-8),12);
            limb.To(R(35,-29),R(-35,-29),start,6);
            skin.AddPolygon(limb.Points.ToArray());
        }
        return skin;
    }

    private Contour PeekBody()
    {
        // Pin the bottom to the authored hip-to-edge distance, even for
        // earlier rigs whose scene root was not at the frame anchor.
        PointF Rail(float x)=>B(1,x,99);
        var shoulder=Mix(B(2,-23,-119),B(4,-116,-103),.45f);
        var neck=Mix(B(4,111,-53),B(5,78,-7),.55f);
        var c=new Contour(shoulder);
        c.To(B(4,-38,-117),B(5,54,-62),neck);
        c.To(B(5,118,71),Rail(327),Rail(272));
        c.To(Rail(152),Rail(-32),Rail(-121),60);
        c.To(Rail(-124),B(1,-125,78),B(1,-125,61));
        c.To(B(1,-125,-14),B(2,-102,-117),shoulder);
        return c;
    }

    // Draw a single pair behind the ledge, independent of the head.
    private void PeekPaws(float amount)
    {
        foreach(int j in new[]{13,16})
        {
            float scale=paw*(j==13?1:.91f);
            PointF Q(float x,float y)=>B(j,x*scale,y*scale-60*(1-amount));
            using var hand=new GraphicsPath();
            hand.AddBezier(Q(-55,-83),Q(-53,-20),Q(-38,37),Q(-5,38));
            hand.AddBezier(Q(-5,38),Q(28,39),Q(46,-13),Q(47,-83));
            using var skin=new SolidBrush(Fade(look.Fur,amount));
            g.FillPath(skin,hand);
            if(look.TintedPaws)MintTip(hand,Q(0,14),amount);
            if(look.Socks)WolfSock(hand,Q,amount);
            if(look.GoldGuard&&j==13)GoldGuard(hand,Q,amount,-18);
            else if(look.WrapPaw&&j==13)Wrap(hand,(x,y)=>Q(x,y-8),amount);
            using var ink=Stroke(Fade(look.Line,amount),look.Stroke);
            g.DrawPath(ink,hand);
        }
    }

    // Two wrists share a single crease while their toes rest behind the tail.
    // Use the midpoint of the moving paw bones so the crease cannot double up.
    private void RestingPaws(float opacity)
    {
        // The wrist is 29 design units above the sole, as in StrideBody.
        // Adjust width about each wrist without moving either contact vertically.
        PointF L(float x,float y)=>B(13,x*paw,y);
        PointF R(float x,float y)=>B(16,x*paw,y);
        var mid=Mix(L(0,0),R(0,0),.5f);
        PointF M(float x,float y)=>OffsetRoot(mid,x*paw,y);
        const float sole=29;
        var join=M(0,15);
        using var left=new GraphicsPath();
        left.AddBezier(L(-54,-125),L(-40,-84),L(-45,-24),L(-38,7));
        left.AddBezier(L(-38,7),L(-34,24),L(-20,sole),L(0,sole));
        left.AddBezier(L(0,sole),L(19,sole),M(-9,26),join);
        using var right=new GraphicsPath();
        right.AddBezier(join,M(9,26),R(-19,sole),R(0,sole));
        right.AddBezier(R(0,sole),R(20,sole),R(34,24),R(38,7));
        right.AddBezier(R(38,7),R(45,-24),R(40,-84),R(53,-120));
        using var crease=Stroke(Fade(Detail,opacity),10);
        if(look.Socks||look.TintedPaws)
        {
            // Close each cuff up the shared centre line before clipping.
            using var near=(GraphicsPath)left.Clone();
            near.AddLine(join,M(0,-132));
            using var far=(GraphicsPath)right.Clone();
            far.AddLine(R(53,-120),M(0,-132));
            if(look.TintedPaws)
            {
                MintTip(near,L(0,-16),opacity);
                MintTip(far,R(0,-16),opacity);
            }
            else
            {
                WolfSock(near,L,opacity,true);
                WolfSock(far,R,opacity,true);
            }
        }
        if(look.WrapPaw||look.GoldGuard)
        {
            using var sleeve=(GraphicsPath)left.Clone();
            sleeve.AddLine(join,M(0,-132));
            if(look.GoldGuard)GoldGuard(sleeve,L,opacity,-78);
            else Wrap(sleeve,(x,y)=>L(x,y-62),opacity,15);
        }
        g.DrawPath(crease,left);
        g.DrawPath(crease,right);
        g.DrawBezier(crease,M(-2,-132),M(0,-100),M(-2,-23),join);
    }

    private void Paws(float sit,float hang,float curl)
    {
        if(curl>.01f)
        {
            // One folded hock, separate from the outer coil and the tail.
            using var crease=Stroke(Fade(Detail,curl),8);
            g.DrawBezier(crease,B(19,-75,12),B(19,-20,4),B(19,17,24),B(19,31,62));
        }
        float gait=Math.Clamp((pose.Side-pose.Flat)*(1-Air),0,1);
        if(pose.Procedural&&hang>.01f)
        {
            float show=Math.Clamp((hang-.3f)/.55f,0,1);
            using var ink=Stroke(Fade(Detail,show),9);
            foreach(int j in new[]{19,22})
            {
                PointF Q(float x,float y)=>PawPoint(j,x,y);
                using var sole=new GraphicsPath();
                if(j==19)
                {
                    sole.AddBezier(Q(4,-43),Q(24,-41),Q(37,-26),Q(44,-9));
                    sole.AddBezier(Q(44,-9),Q(52,37),Q(-31,49),Q(-43,10));
                    sole.AddBezier(Q(-43,10),Q(-59,-22),Q(-30,-51),Q(4,-43));
                    g.DrawBezier(ink,Q(4,-43),Q(24,-41),Q(37,-26),Q(44,-9));
                }
                else
                {
                    float sweep=Math.Clamp((At(19).Y-At(22).Y)/42,-1,1);
                    PointF R(float x,float y)=>Q(x-sweep*y*.5f,y+sweep*x*.44f);
                    sole.AddBezier(R(-43,20),R(-65,-54),R(44,-70),R(47,15));
                    g.DrawPath(ink,sole);
                    sole.AddBezier(R(47,15),R(44,52),R(-36,57),R(-43,20));
                }
                if(look.TintedPaws)MintTip(sole,Q(0,12),show);
                if(show>.01f)ProtectPaw(sole);
                Pads(j,sole,paw,show);
            }
        }
        else if(gait+hang>.01f)
        {
            foreach(int j in new[]{19,22})
            {
                if(pose.Has("recoil")&&j==22)continue;
                float sign=j==19?-1:1;
                PointF Q(float x,float y)=>PawPoint(j,x*sign,y);
                using var arch=new GraphicsPath();
                arch.AddBezier(Q(-43,9),Q(-47,-23),Q(-16,-42),Q(13,-37));
                arch.AddBezier(Q(13,-37),Q(32,-35),Q(42,-19),Q(41,4));
                using var edge=Stroke(Fade(Detail,hang*(1.7f-.7f*hang)),8);
                if(hang>.5f)g.FillPath(fur,arch);
                g.DrawPath(edge,arch);
                arch.AddBezier(Q(41,4),Q(38,42),Q(-36,47),Q(-43,9));
                if(look.TintedPaws)MintTip(arch,Q(0,12),hang);
                Pads(j,arch,paw,hang);
            }
        }
        if(pose.Flat>0&&pose.Reach>0)return;
        float paired=pose.Procedural?Math.Clamp((sit-.44f)/.23f,0,1):0;
        if(pose.RestAmount>0)
        {
            if(sit>.02f)RestingPaws(sit* sit);
            return;
        }
        if(paired>.99f&&pose.Comic?.Gesture=="stomp")
        {
            int lifted=pose.Stomp>0?13:16;
            foreach(int j in new[]{29-lifted,lifted})
                IndependentPaw(j,B(j,j==13?-11:11,-124+(lifted==j?Math.Abs(pose.Stomp)*45:0)),39,1);
            return;
        }
        if(paired>0)RestingPaws(paired);
        if(paired>=1)return;
        float w=Math.Clamp(sit+hang+gait,0,1);
        if(w<.02f)return;
        foreach(int j in new[]{13,16})
        {
            float sign=j==13?-1:1;
            PointF Q(float x,float y)=>PawPoint(j,x*sign,y);
            using var hand=new GraphicsPath();
            // A shallow curved cuff for a seated paw, a turned wrist when
            // carried and a flattened supporting foot during the stride.
            float drop=22+8*gait+22*hang;
            float shift=-hang*15;
            if(pose.Procedural&&sit>.5f)
            {
                hand.AddBezier(Q(-32,-17),Q(-25,8),Q(-30,drop-3),Q(3,drop));
                hand.AddBezier(Q(3,drop),Q(36,drop-1),Q(37,drop-18),Q(32,-11));
            }
            else
            {
            hand.AddBezier(Q(-43,-32),Q(-41,drop-11),Q(-32,drop+3),Q(shift,drop));
            hand.AddBezier(Q(shift,drop),Q(26+shift,drop-2),Q(47+shift,drop-16),Q(44+shift,-25));
            }
            float ink=Math.Clamp((pose.Procedural?0:sit)+hang*1.8f+.025f*gait,0,1);
            if(sit>.01f&&!pose.Procedural)g.FillPath(fur,hand);
            bool wrapped=(look.WrapPaw||look.GoldGuard)&&j==13;
            if(wrapped&&pose.Procedural&&gait>.84f)
            {
                // Follow the projected supporting paw rather than an upright cuff.
                hand.Reset();
                hand.AddBezier(Q(-43,-13),Q(-36,14),Q(-20,26),Q(0,29));
                hand.AddBezier(Q(0,29),Q(23,27),Q(39,2),Q(51,-8));
            }
            if(look.TintedPaws&&hang>.01f)MintTip(hand,Q(0,18),hang);
            if((look.Socks)&&hang>.5f)WolfSock(hand,Q,hang);
            if(wrapped&&paired<.5f)
            {
                if(look.GoldGuard)GoldGuard(hand,(x,y)=>Q(-x,y),w*(1-paired),-6);
                else Wrap(hand,(x,y)=>Q(-x,y),w*(1-paired));
            }
            using var pen=Stroke(Fade(Detail,(wrapped?w:ink)*(1-paired)),8);
            g.DrawPath(pen,hand);
            if(ink>.01f)ProtectPaw(hand,j==16);
            Pads(j,hand,paw,w);
        }
    }

    // A single left paw follows joint 13 through the entire landing.
    private void Forelimbs()
    {
        float flat=pose.Has("pull")||pose.Has("catch")||pose.Has("recoil")?0:pose.Flat;
        float air=flat>0?pose.Reach:Air,roll=pose.Dizzy;
        float w=Math.Clamp(Math.Max(air+flat,roll),0,1);
        if(w<.06f)return;
        PointF Q(float x,float y)=>B(13,x*paw*w,y*paw*w);
        using var hand=new GraphicsPath();
        if(roll>air+flat)
        {
            // Local origin is the near wrist. Follow the elbow instead of
            // offsetting the wrap across the face onto the far foreleg.
            var axis=Unit(V(At(12))-V(At(13)));
            var cross=new Vector2(axis.Y,-axis.X);
            PointF Cuff(float x,float y)=>P(V(At(13))+(cross*x+axis*y)*paw*w);
            hand.AddBezier(Cuff(-47,72),Cuff(-44,25),Cuff(-35,-29),Cuff(0,-29));
            hand.AddBezier(Cuff(0,-29),Cuff(34,-29),Cuff(47,24),Cuff(47,72));
            g.FillPath(fur,hand);
            if(look.TintedPaws)MintTip(hand,Cuff(0,-12),w);
            if(look.GoldGuard)GoldGuard(hand,(x,y)=>Cuff(x,-y),w,-17);
            else if(look.WrapPaw)Wrap(hand,(x,y)=>Cuff(x,y+10),w);
        }
        else
        {
            float t=flat/(air+flat);
            PointF F(float x,float y,float u,float v)=>Q(x+(u-x)*t,y+(v-y)*t);
            // Keep both edges in the same winding as the visible side
            // changes from the outside of the wrist to the inside.
            var start=F(-12,-17,48,-57);
            var end=F(8,49,12,28);
            using var inside=new GraphicsPath();
            hand.AddBezier(start,F(34,3,55,-23),F(43,45,53,28),end);
            inside.AddBezier(end,F(-45,59,-38,-1),F(-62,27,3,-40),start);
            using var sleeve=(GraphicsPath)hand.Clone();
            sleeve.AddPath(inside,true);
            using var fill=new SolidBrush(Fade(look.Fur,w));
            g.FillPath(fill,sleeve);
            if(look.TintedPaws)MintTip(sleeve,end,w);
            if(look.Socks)WolfSock(sleeve,Q,w);
            if(look.GoldGuard)GoldGuard(sleeve,Q,w,12-26*t);
            else if(look.WrapPaw)Wrap(sleeve,(x,y)=>Q(x-6+36*t,y+27-36*t),w);
            using var innerInk=Stroke(Fade(look.Line,w*t),8);
            g.DrawPath(innerInk,inside);
            using var outerInk=Stroke(Fade(look.Line,w*(1-t)),10);
            g.DrawPath(outerInk,hand);
            return;
        }
        using var stroke=Stroke(Fade(look.Line,w),10);
        g.DrawPath(stroke,hand);
        Pads(13,hand,paw*w,w);
    }

    private void Wrap(GraphicsPath shape,Func<float,float,PointF> at,float opacity,float width=21)
    {
        var state=g.Save();
        g.SetClip(shape,CombineMode.Intersect);
        // The tape runs across the forearm in every pose. Project the
        // elbow-to-wrist vector into the same local basis as the cuff.
        var along=V(At(13))-V(At(12));
        var u=V(at(1,0))-V(at(0,0));
        var v=V(at(0,1))-V(at(0,0));
        float dx=Vector2.Dot(along,u),dy=Vector2.Dot(along,v);
        float slope=-Math.Clamp(dx*dy/(dy*dy+900f),-.46f,.46f);
        PointF Tape(float x,float y)=>at(x,y+slope*x);
        using var strip=new GraphicsPath();
        strip.AddPolygon(new PointF[]{Tape(-53,-width),Tape(53,-width),Tape(53,width),Tape(-53,width)});
        using var cloth=new SolidBrush(Fade(look.Wrap,opacity));
        g.FillPath(cloth,strip);
        using var thread=Stroke(Fade(look.WrapSeam(false),opacity),5);
        g.DrawBezier(thread,Tape(-54,-9),Tape(-17,3),Tape(24,6),Tape(54,6));
        g.Restore(state);
    }
}
