using System.Drawing;
using System.Numerics;
using CakePet.Core;

namespace CakePet.Windows.CursorRig;

internal sealed partial class CatSurface
{
    // Two smear exposures replace the facial features entirely.
    private void ShakeHead(PointF center,float phase)
    {
        float sign=phase<.5f?1:-1;
        PointF Q(float x,float y)=>Offset(center,sign*x,y);
        using var ink=Stroke(Black,11);
        using var light=Stroke(look.Fur,25);
        g.FillEllipse(fur,Box(center,210,112));
        for(int side=-1;side<=1;side+=2)
        {
            var peak=Q(116*side,-134);
            g.FillPolygon(fur,new PointF[]{Q(16*side,-91),peak,Q(182*side,-42)});
            g.DrawBezier(ink,Q(38*side,-105),Q(102*side,-130),peak,Q(152*side,-72));
        }
        for(int k=0;k<5;k++)
        {
            float y=-69+40*k;
            float dx=(k%2==0?1:-1)*(26+7*k);
            float w=202+39*MathF.Sin(k*2+phase);
            g.DrawBezier(light,Q(dx-w,y-28),Q(dx-w-28,y+12),Q(dx+w+32,y+17),Q(dx+w,y-22));
            g.DrawBezier(ink,Q(dx-w-14,y-21),Q(dx-w-21,y+5),Q(dx-w+8,y+6),Q(dx-w+64+k*9,y+9));
            g.DrawBezier(ink,Q(dx+w-75,y+8),Q(dx+w-16,y+6),Q(dx+w,y+2),Q(dx+w-9,y-23));
            if(k%2==1)g.DrawBezier(ink,Q(-49+dx,y+7),Q(-25+dx,y+12),Q(8+dx,y+12),Q(64+dx,y+8));
        }
        if(look.WolfLock||look.Whiskers=="wolf"||look.Visor)WolfAccessories();
        if(look.Whiskers=="coffee"||look.Shades)CoffeeAccessories();
        if(look.CrownHorns)CrownHorns();
        else if(look.DragonHorns)DragonHorns();
        if(look.SilkHat)SilkHat();
        else if(look.RangerHat)RangerHat();
        if(look.MoonHook)MoonHook();
        if(look.NightFlower)NightFlower();
        if(look.IceFlower)IceFlower();
        if(look.RubyDrop)RubyDrop();
        if(look.CloudEarring)CloudEarring();
        if(look.FireflyClip)FireflyClip();
        if(look.EarTag)
            EarTag(Offset(center,146,-88),Matrix3x2.CreateRotation(.18f*sign));
        if(look.Blush||look.Mole)
        {
            using var blush=new SolidBrush(look.Mark);
            using var mole=new SolidBrush(look.Pupil);
            if(look.Blush)for(int j=-1;j<=1;j+=2)g.FillEllipse(blush,Box(Q(113*j,50),43,21));
            if(look.Mole)g.FillEllipse(mole,Box(Offset(center,144+sign*12,39),6,6));
            using var cord=Stroke(Color.FromArgb(220,48,35),10);
            g.DrawBezier(cord,Q(-77,120),Q(-45,129),Q(35,133),Q(67,121));
            Bell(Q(-12,141),Vector2.UnitY,1);
        }
        g.DrawBezier(ink,Q(-108,102),Q(-24,133),Q(69,115),Q(97,106));
    }

    private static readonly Color CoffeeFur=Color.FromArgb(255,
        Color.FromArgb(Convert.ToInt32(CatTemplates.Default("furColor","咖啡喵"),16)));

    private void BandedFish(float scale,float degrees)
    {
        using var body=new GraphicsPath();
        body.AddBezier(-144,-19,-66,-71,148,-93,239,-9);
        body.AddBezier(239,-9,261,19,116,94,-36,53);
        body.AddBezier(-36,53,-84,41,-107,22,-144,19);
        body.AddBezier(-144,19,-176,64,-241,88,-237,51);
        body.AddBezier(-237,51,-232,21,-214,9,-208,0);
        body.AddBezier(-208,0,-225,-10,-262,-64,-218,-63);
        body.AddBezier(-218,-63,-188,-63,-157,-37,-144,-19);
        body.CloseFigure();
        bool coffee=look.Food=="咖啡喵";
        var color=coffee?(look.Coffee?look.Fur:CoffeeFur):Color.FromArgb(96,151,139);
        using var fill=new SolidBrush(color);
        using var band=new SolidBrush(coffee?Color.White:Color.FromArgb(200,50,50));
        using var outline=Stroke(coffee?Color.FromArgb(36,17,31):Black,line.Width/Math.Clamp(scale,.5f,1f));
        using var cross=Stroke(coffee?Color.Black:Color.FromArgb(23,78,70),coffee?13:9);
        g.FillPath(fill,body);
        if(coffee)
        {
            var state=g.Save();
            g.SetClip(body,CombineMode.Intersect);
            g.FillRectangle(Brushes.Black,-270,-120,128,240);
            g.Restore(state);
        }
        g.FillPolygon(band,new PointF[]{new(-144,-19),new(-110,-36),new(-110,26),new(-144,19)});
        g.DrawPath(outline,body);
        // Keep the X legible even when the fish is tilted by 45 degrees.
        g.TranslateTransform(174,-9);
        g.RotateTransform(-degrees);
        float radius=coffee?20:15;
        g.DrawLine(cross,-radius,-radius,radius,radius);
        g.DrawLine(cross,-radius,radius,radius,-radius);
    }

    private FoodPicture? foodPicture;
    private bool DrawPicture(FoodPicture item)
    {
        g.RotateTransform(item.Angle-42);
        g.Picture(item.Path,470*item.Scale,0,0,0,true);
        return true;
    }

    private void Banana()
    {
        using var skin=new GraphicsPath();
        skin.AddBezier(-224,-98,-153,28,81,62,214,-7);
        skin.AddBezier(214,-7,239,-20,249,0,232,21);
        skin.AddBezier(232,21,103,189,-170,129,-231,-66);
        skin.AddLine(-231,-66,-252,-94);
        skin.AddLine(-252,-94,-224,-108);
        skin.CloseFigure();
        using var yellow=new SolidBrush(Color.FromArgb(255,219,65));
        using var shade=new SolidBrush(Color.FromArgb(247,172,39));
        using var edge=Stroke(Color.FromArgb(84,49,32),11);
        using var light=Stroke(Color.FromArgb(255,244,152),10);
        g.FillPath(yellow,skin);
        using var ridge=new GraphicsPath();
        ridge.AddBezier(-231,-66,-170,129,103,189,232,21);
        ridge.AddBezier(232,21,93,125,-137,96,-231,-66);
        g.FillPath(shade,ridge);
        g.DrawBezier(light,-155,-1,-98,43,14,63,96,46);
        g.DrawPath(edge,skin);
        g.DrawLine(edge,-252,-94,-224,-108);
        g.DrawLine(edge,231,-6,238,9);
    }

    private void DrawSolidFood(PointF point,float degrees,float scale)
    {
        var state=g.Save();
        g.TranslateTransform(point.X,point.Y);g.RotateTransform(degrees);g.ScaleTransform(scale,scale);
        if(foodPicture!=null&&DrawPicture(foodPicture)){g.Restore(state);return;}
        if(look.Food=="焦糖糕")
        {
            NightFish(degrees);
            g.Restore(state);
            return;
        }
        if(look.Food=="不死途")
        {
            Banana();
            g.Restore(state);
            return;
        }
        if(look.Food is "糯米团" or "咖啡喵")
        {
            BandedFish(scale,degrees);
            g.Restore(state);
            return;
        }
        if(look.FishArt is {} fishArt)
        {
            // The v1.12 prop already points down-right. Align the painted
            // axis and centre to the jaw-relative coordinates used by Fish.
            g.RotateTransform(-43);
            g.ScaleTransform(.76f,.76f);
            g.TranslateTransform(-478,-488);
            Original(fishArt,false,true);
            g.Restore(state);
            return;
        }
        using var fishInk=Stroke(Black,line.Width/Math.Clamp(scale,.5f,1f));
        using var fish=new GraphicsPath();
        fish.AddBezier(-157,-9,-83,-74,167,-78,237,-17);
        fish.AddBezier(237,-17,276,32,124,57,22,49);
        fish.AddBezier(22,49,-62,46,-111,32,-157,11);
        fish.CloseFigure();g.FillPath(Brushes.White,fish);g.DrawPath(fishInk,fish);
        using var tail=new GraphicsPath();
        tail.AddBezier(-114,-14,-147,-37,-201,-48,-240,-67);
        tail.AddBezier(-240,-67,-244,-41,-216,-21,-218,1);
        tail.AddBezier(-218,1,-219,23,-249,49,-232,68);
        tail.AddLine(-232,68,-114,10);tail.CloseFigure();
        g.FillPath(Brushes.White,tail);g.DrawPath(fishInk,tail);
        using var fine=Stroke(Black,7);
        for(int j=-1;j<=1;j++)g.DrawLine(fine,-200,j*25,-169,j*12);
        g.FillEllipse(Brushes.Black,135,-22,43,23);
        g.Restore(state);
    }
    // Attach to the same ear before the whole rig is mirrored. Use the
    // deformed outer edge for position and the ear basis for rotation.
    private void EarTag(PointF edge,Matrix3x2 ear)
    {
        var axis=Vector2.TransformNormal(new Vector2(.93f,.37f),ear);
        var down=Vector2.TransformNormal(new Vector2(-.37f,.93f),ear);
        // Let the tag tuck over the ear in low poses near the sprite edge.
        var half=Vector2.Abs(axis)*31+Vector2.Abs(down)*13+new Vector2(6);
        var center=Vector2.Clamp(V(edge)+axis*44-down*12,half,new Vector2(1000)-half);
        PointF Q(float x,float y)=>P(center+axis*(x-44)+down*y);
        var tag=new[]{Q(13,-13),Q(75,-13),Q(75,13),Q(13,13)};
        using var red=new SolidBrush(Color.FromArgb(230,58,43));
        using var ink=Stroke(Black,8);
        g.DrawLine(ink,edge,Q(15,0));
        g.FillPolygon(red,tag);
        g.DrawPolygon(ink,tag);
    }

    private void Pat(float t,Matrix3x2 m)
    {
        var state=g.Save();
        using var matrix=new Matrix(m.M11,m.M12,m.M21,m.M22,m.M31,m.M32);
        g.MultiplyTransform(matrix,MatrixOrder.Prepend);
        g.TranslateTransform(220*t-108,0);
        // The wrist turns down on the rightward stroke. Keep the same
        // thumb, cuff and seam outline for the seated and ledge poses.
        float turn=Math.Clamp((t-.54f)/.36f,0,1);
        g.RotateTransform(5+36*turn+12*Math.Clamp((.54f-t)/.25f,0,1));
        bool white=look.Still=="白酥";
        bool ledge=pose.Peek>.5f;
        using var back=new SolidBrush(white?Color.White:Color.FromArgb(62,62,62));
        using var band=new SolidBrush(white?Color.White:
            ledge?Color.FromArgb(206,166,69):Color.FromArgb(231,186,78));
        using var cuff=new SolidBrush(white?Color.White:
            ledge?Color.FromArgb(224,159,39):Color.FromArgb(225,159,40));
        using var glove=new GraphicsPath();
        glove.AddBezier(-102,10,-106,-51,-12,-79,67,-32);
        glove.AddBezier(67,-32,85,-22,99,-11,105,0);
        glove.AddBezier(105,0,90,33,48,69,-5,60);
        glove.AddLine(-5,60,-23,34);
        glove.AddBezier(-23,34,-55,57,-124,46,-102,10);
        glove.CloseFigure();
        g.FillPath(back,glove);
        using var seam=Stroke(Black,10);
        var clip=g.Save();
        g.SetClip(glove,CombineMode.Intersect);
        if(!white)
        {
            using var stripe=Stroke(ledge?band.Color:Color.FromArgb(246,197,80),10);
            g.DrawBezier(stripe,-32,-11,-16,-33,10,-51,37,-55);
        }
        // Two distinct golds meet along the notched edge of the cuff.
        using var trim=new GraphicsPath();
        trim.AddBezier(-23,34,-15,3,26,-32,70,-33);
        trim.AddLine(70,-33,126,-28);
        trim.AddLine(126,-28,124,84);
        trim.AddLine(124,84,-1,84);
        trim.CloseFigure();
        g.FillPath(band,trim);
        g.DrawBezier(seam,-23,34,-15,3,26,-32,70,-33);
        using var opening=new GraphicsPath();
        opening.AddBezier(-5,61,0,34,23,13,47,4);
        opening.AddLine(47,4,42,-19);
        opening.AddLine(42,-19,61,-4);
        opening.AddBezier(61,-4,77,-7,91,-6,107,0);
        opening.AddLine(107,0,107,77);
        opening.AddLine(107,77,-5,77);
        g.FillPath(cuff,opening);
        g.DrawPath(seam,opening);
        g.Restore(clip);
        g.DrawPath(line,glove);
        g.DrawBezier(seam,-102,10,-96,4,-84,0,-71,-2);
        g.Restore(state);
    }

    // The original six wind frames include irregular gaps, wisps and secondary
    // strokes. Recolour their luminance without rotating a repeated pattern.
    private void Original(string key,bool tint,bool followFacing=false)
    {
        var color=look.Fur;
        var edge=color.GetBrightness()<.5f?Color.FromArgb(232,235,245):look.Line;
        bool map=tint&&color.ToArgb()!=Color.White.ToArgb();
        g.Picture("@"+key,1000,0,map?color.ToArgb():0,map?edge.ToArgb():0,false);
    }

    private void DrawLayer(CatLayer layer)
    {
        float t=layer.Phase;
        var mount=Mount(layer.Mount);
        var head=P(mount.Translation);
        using var fine=Stroke(Black,8);
        switch(layer.Kind)
        {
            case "still": Original("Still."+look.Still,false);break;
            case "food":
                if(look.Food=="谐乐小喵"){BerryCake(head,-8,1.48f);break;}
                if(look.Food=="薄荷猫"){Potion(Offset(head,-47,-212),-12,2,1);break;}
                if(look.Food=="萤绒绒"){OakRoll(head,-12,1.45f);break;}
                if(look.Food is "狼咪" or "冰糕"){Handheld(head,-12,1.35f);break;}
                if(look.MilkTea){BubbleTea(new PointF(500,500-TeaHeight/2),1);break;}
                if(look.FishArt is {} fishArt)Original(fishArt,false,true);
                else DrawSolidFood(head,look.Food=="不死途"?8:42,1);
                break;
            case "wind": Original("Wind.roll-"+(1+(int)MathF.Round(t*6)%6),true);break;
            case "wait":
                if(Missed||Low){ReactionMark(head,t);break;}
                for(int j=0;j<8;j++)
                {
                    float a=j*MathF.PI/4;
                    var c=head;
                    using var spoke=Stroke(Color.FromArgb(45+(j+8-(int)(8*t))%8*30,
                        look.Fur.GetBrightness()<.55f?Color.White:Color.FromArgb(29,33,39)),21);
                    g.DrawLine(spoke,Offset(c,40*MathF.Cos(a),40*MathF.Sin(a)),Offset(c,77*MathF.Cos(a),77*MathF.Sin(a)));
                }
                break;
            case "pat":Pat(t,mount);break;
            case "joy":
                for(int j=0;j<4;j++)
                {
                    float a=.5f+j*MathF.PI/2+t*.58f;
                    // On the ledge the lower arc would pass through the paws
                    // and below the canvas. Keep the two low accents at the sides.
                    var c=pose.Peek>.99f ? j switch
                    {
                        0=>Offset(head,286-35*t,42+88*t),
                        1=>Offset(head,-397+10*t,110-95*t),
                        2=>Offset(head,-303+79*t,-148-92*t),
                        _=>Offset(head,167+91*t,-247+60*t)
                    } : Offset(head,316*MathF.Cos(a),240*MathF.Sin(a));
                    float r=32+9*MathF.Sin(7*t+j);
                    if(j%2==0)
                    {
                        using var dark=Stroke(Detail,15);
                        using var white=Stroke(Paper,7);
                        foreach(var pen in new[]{dark,white})
                        {
                            g.DrawLine(pen,Offset(c,-r,3),Offset(c,r,-3));
                            g.DrawLine(pen,Offset(c,-5,-r*1.4f),Offset(c,5,r*1.4f));
                        }
                    }
                    else
                    {
                        var flower=new PointF[36];
                        for(int k=0;k<36;k++)
                        {
                            float w=MathF.PI*k/18,length=r*(1-.25f*MathF.Cos(w*4));
                            flower[k]=Offset(c,length*MathF.Cos(w),length*MathF.Sin(w));
                        }
                        using var petals=new SolidBrush(look.Still=="芝麻酥"
                            ?(j==1?Color.FromArgb(255,194,91):Color.FromArgb(142,36,45)):Color.FloralWhite);
                        g.FillClosedCurve(petals,flower);g.DrawClosedCurve(line,flower);
                    }
                }
                break;
            case "shake":
                ShakeHead(head,t);
                break;
            case "feed":
                if(look.Food=="谐乐小喵"){FeedCake(head,t,true);break;}
                if(look.Food=="薄荷猫"){DrinkPotion(head,t);break;}
                if(look.Food=="萤绒绒"){FeedCake(head,t,false);break;}
                if(look.Food is "狼咪" or "冰糕"){FeedHandheld(head,t);break;}
                if(look.MilkTea){SipTea(head,t,false);break;}
                // The cavity and upper rim are already painted. Bring the
                // complete prop to the jaw, then draw only the near lip over it.
                float startX=Math.Min(282,839-head.X);
                float bite=Math.Clamp((t-.48f)/.52f,0,1);
                bite*=bite*(3-2*bite);
                float initial=look.FishArt!=null?.8f:.74f;
                float scale=initial+(.34f-initial)*bite;
                const float angleIn=126;
                float rad=angleIn*MathF.PI/180;
                float reach=240*scale-8;
                DrawSolidFood(Offset(head,startX*(1-t)-reach*MathF.Cos(rad)*t,
                    (-320-193*pose.Peek)*(1-t)-reach*MathF.Sin(rad)*t),angleIn,scale);
                if(pose.Mouth>=.2f&&bite>0)
                {
                    using var lip=new GraphicsPath();
                    LowerLip(lip);
                    g.DrawPath(line,lip);
                }
                break;
            case "catch":
                if(look.Food is "狼咪" or "冰糕")
                {
                    Handheld(new PointF(head.X,Math.Min(head.Y+39,941)),-5+10*t,.56f);
                    break;
                }
                if(look.MilkTea){SipTea(head,t,true);break;}
                // Keep the nose of the fish at the jaw. The tail stays low as
                // the head leans back, then swings free on the last pull.
                float angle=-99-14*t;
                float size=.51f;
                float axis=angle*MathF.PI/180;
                DrawSolidFood(Offset(head,-204*size*MathF.Cos(axis),-204*size*MathF.Sin(axis)),angle,size);
                break;
            case "roll":
                for(int j=0;j<3;j++)
                {
                    float start=360*t+j*120+7;
                    g.DrawArc(line,Box(head,377,377),start,34);
                    g.DrawArc(fine,Box(head,400,400),start+5,23);
                    if(j==0)g.DrawArc(fine,Box(head,423,423),start+11,12);
                }
                break;
        }
    }
}
