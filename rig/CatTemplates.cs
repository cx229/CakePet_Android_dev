using System.Text.Json;
using System.Text.Json.Nodes;

namespace CakePet.Core;

public static class CatTemplates
{
    private static readonly JsonObject Palettes=Load();
    private static JsonObject Load()
    {
        using var stream=typeof(CatTemplates).Assembly.GetManifestResourceStream("CakePet.CatTemplates")!;
        return JsonNode.Parse(stream)!.AsObject();
    }
    // Missing overrides retain the original artwork, including packs saved before
    // the face, ear and accessory controls became independent.
    public static string FeatureDefault(string key,string face)=>key switch
    {
        "faceContour"=>face=="coffee"?"round":"normal",
        "cheekFur"=>face is "wolf" or "trailblazer" or "robin" or "ranger" or "mint"?face:"smooth",
        "whiskers"=>face is "wolf" or "coffee" or "caramel" or "xiao" or "wanderer"?face:"none",
        "chinStyle"=>face switch {
            "wolf"=>"oval","mint" or "firefly"=>"arc","caramel" or "march"=>"wide",
            "ranger"=>"point","robin"=>"wave",_=>"none"},
        "earShape"=>"cat",
        "innerEar"=>face switch{
            "wolf" or "coffee" or "firefly" or "mint" or "robin" or "ranger" or "trailblazer" or "xiao" or "wanderer"=>face,
            "caramel" or "march"=>"pink",_=>"plain"},
        "forehead"=>face switch{"xiao"=>"gem","wanderer"=>"zigzag","ranger"=>"brows",_=>"none"},
        "chestStyle"=>face is "firefly" or "mint" or "ranger" or "robin" or "caramel" or "march"?"oval":"none",
        "pawStyle"=>face switch{
            "firefly" or "mint" or "ranger" or "caramel" or "march" or "xiao" or "wanderer"=>"tint",
            "wolf"=>"sock",_=>"none"},
        "detailStyle"=>face=="snow"?"gray":"auto",
        "tipStyle"=>face switch{"xiao" or "wanderer"=>"short","march"=>"angular",_=>"pale"},
        "mouthStyle"=>face switch{
            "mint"=>"smile","" or "yuan" or "wolf" or "snow" or "firefly"=>"auto",_=>"hidden"},
        "outingMouth"=>face switch{
            "nuomi" or "yue" or "teng"=>"angle","wolf"=>"triangle",
            "" or "snow" or "firefly" or "mint"=>"smile",_=>"auto"},
        _=>""
    };
    public static string[] Names=>Palettes.Select(p=>p.Key).ToArray();
    public static string Default(string field)=>Default(field,null);
    public static string Default(string field,string? preset)=>
        Palettes[preset!=null&&Palettes.ContainsKey(preset)?preset:"白酥"]![field]?.ToString()??
        (field=="stripeTipColor"?"F2EAF9":"FFFFFF");

    public static bool IsFoodArt(string? art)=>art is "白酥" or "芝麻酥" or "milk" or "糯米团" or "雪花酥" or "狼咪" or "咖啡喵" or "萤绒绒" or "焦糖糕" or "冰糕" or "不死途" or "薄荷猫" or "谐乐小喵";

    // Presets supply a default. An explicit selection survives a coat change.
    public static string Food(JsonElement form)
    {
        string Field(string key)=>form.ValueKind==JsonValueKind.Object&&
            form.TryGetProperty(key,out var v)&&v.ValueKind==JsonValueKind.String?v.GetString()!:"";
        string choice=Field("foodChoice");
        if(IsFoodArt(choice)||choice.StartsWith("custom-",StringComparison.Ordinal))return choice;
        string art=Field("foodArt");
        if(art=="冰糕"||art==""&&(Field("preset")=="冰糕"||Field("faceStyle")=="march"))return "冰糕";
        if(art=="焦糖糕"||art==""&&(Field("preset")=="焦糖糕"||Field("faceStyle")=="caramel"))return "焦糖糕";
        // Ranger originally shipped with a white fish placeholder.
        if(art=="不死途"||art is ("" or "白酥")&&(Field("preset")=="不死途"||Field("preset")==""&&Field("faceStyle")=="ranger"))
            return "不死途";
        if(art=="谐乐小喵"||art==""&&(Field("preset")=="谐乐小喵"||Field("faceStyle")=="robin"))return "谐乐小喵";
        if(art=="薄荷猫"||art==""&&(Field("preset")=="薄荷猫"||Field("faceStyle")=="mint"))return "薄荷猫";
        if(art=="萤绒绒"||art==""&&(Field("preset")=="萤绒绒"||Field("faceStyle")=="firefly"))return "萤绒绒";
        if(art=="咖啡喵"||art==""&&(Field("preset")=="咖啡喵"||Field("faceStyle")=="coffee"))return "咖啡喵";
        if(art=="狼咪"||art==""&&(Field("preset")=="狼咪"||Field("faceStyle")=="wolf"))return "狼咪";
        // The initial snow preset inherited sesame art. Explicit choices above still win.
        if(art=="雪花酥"||art is ("" or "芝麻酥")&&(Field("preset")=="雪花酥"||Field("faceStyle")=="snow"))
            return "雪花酥";
        if(art=="糯米团"||art==""&&(Field("preset") is "糯米团" or "月咪" or "腾咪"||Field("faceStyle") is "yue" or "teng"))return "糯米团";
        if(art=="芝麻酥"||art==""&&Field("preset")=="芝麻酥")return "芝麻酥";
        // Early Yuan packages shipped with the white fish placeholder.
        return art=="milk"||Field("faceStyle")=="yuan"&&Field("still") is ("" or "元咪")?"milk":"白酥";
    }

    // Export a complete palette with the package, independent of installed presets.
    public static void Apply(JsonObject form,string name)
    {
        var palette=Palettes[name]?.AsObject()??throw new InvalidDataException("找不到形象模板");
        form["model"]="baisu/2";
        form["preset"]=name;
        form.Remove("faceStyle");
        foreach(string field in new[]{"faceContour","cheekFur","whiskers","chinStyle","chinColor","earShape",
            "wolfLock","jadeCurl","blush","mole","innerEar","forehead","cheekGems","noseLines","innerEarColor","innerEarAccentColor",
            "chestStyle","chestColor","pawStyle","pawColor","detailStyle","tipStyle","mouthStyle","outingMouth"})form.Remove(field);
        foreach(var key in new[]{"stripeStyle","stripeTipColor","highlightColor","eyeFill","eyeRimColor","eyeLineColor","eyeAccentColor","lightEars","glowTail"})form.Remove(key);
        foreach(string field in new[]{"eyeStyle","bell","stars","skinName","brushTail","whiteTip","dragonHorns","jadeScales","jadeEars","jadeTail",
            "crownHorns","cloudEarring","tasselCollar","goldGuard","darkEars","cloudTail",
            "starPatch","rubyDrop","starCollar","brassRing","seafoamTail",
            "trailScarf","jadeBeads","jadeStreak","knotCharm","windCharm","indigoTail","silkHat","iceFlower","nightFlower","moonHook","petalCollar","rangerHat","crescentCollar","songHalo","featherWings","starCape","lilacTail"})form.Remove(field);
        form.Remove("bow");
        form.Remove("earTag");
        form.Remove("visor");
        form.Remove("shades");
        form.Remove("scarf");
        form.Remove("fireflyClip");
        form.Remove("goldRibbon");
        foreach(var pair in palette)form[pair.Key]=pair.Value?.DeepClone();
    }
    // Old copies live in user packages. Compare the bytes, never just a familiar filename.
    public static bool OldSesame(JsonElement form)
    {
        bool Same(string key,string value)=>form.ValueKind==JsonValueKind.Object&&form.TryGetProperty(key,out var field)&&
            field.ValueKind==JsonValueKind.String&&field.ValueEquals(value);
        return Same("preset","芝麻酥")&&Same("pattern","tabby")&&Same("furColor","555666")&&
            Same("irisColor","FFDC91")&&Same("outlineColor","191921")&&Same("pupilColor","201B23")&&Same("markColor","858595");
    }
    public static JsonElement Upgrade(JsonElement form)
    {
        // Only migrate the complete, unedited R2 palette. Preserve accessories
        // and any user-selected colours or switches on custom pets.
        bool Match(string key,string value)=>form.ValueKind==JsonValueKind.Object&&
            form.TryGetProperty(key,out var x)&&x.ValueKind==JsonValueKind.String&&x.ValueEquals(value);
        if(Match("preset","元咪")&&Match("faceStyle","yuan")&&
            Match("furColor","FFF8EF")&&Match("markColor","FAD9CE"))
        {
            var yuan=JsonNode.Parse(form.GetRawText())!.AsObject();
            foreach(string field in new[]{"furColor","markColor"})
                yuan[field]=Palettes["元咪"]![field]!.DeepClone();
            using var result=JsonDocument.Parse(yuan.ToJsonString());return result.RootElement.Clone();
        }
        bool previous=Match("preset","芝麻酥")&&Match("pattern","mask")&&Match("furColor","475972")&&
            Match("markColor","293343")&&Match("irisTop","992331")&&Match("irisColor","FFCE61")&&
            Match("pupilColor","08070A");
        if(!OldSesame(form)&&!previous)return form;
        var obj=JsonNode.Parse(form.GetRawText())!.AsObject();
        if(previous)
        {
            foreach(string key in new[]{"furColor","markColor","irisTop","irisColor","pupilColor"})
                obj[key]=Palettes["芝麻酥"]![key]!.DeepClone();
        }
        else Apply(obj,"芝麻酥");
        using var doc=JsonDocument.Parse(obj.ToJsonString());
        return doc.RootElement.Clone();
    }
    public static bool NeedsClock(JsonElement form,string mode)
    {
        if(!HasAttachments(form))return false;
        foreach(var item in form.GetProperty("attachments").EnumerateArray())
        {
            if(item.ValueKind!=JsonValueKind.Object)continue;
            if(item.TryGetProperty("mode",out var filter)&&filter.ValueKind==JsonValueKind.String&&
                !filter.ValueEquals("")&&!filter.ValueEquals(mode))continue;
            if(item.TryGetProperty("clip",out _)||
                item.TryGetProperty("res",out var res)&&res.ValueKind==JsonValueKind.String&&
                res.GetString()!.EndsWith(".gif",StringComparison.OrdinalIgnoreCase))return true;
            foreach(string key in new[]{"start","duration"})
                if(item.TryGetProperty(key,out var n)&&n.ValueKind==JsonValueKind.Number&&n.TryGetDouble(out var ms)&&ms>0)return true;
        }
        return false;
    }
    public static bool HasAttachments(JsonElement form)=>form.ValueKind==JsonValueKind.Object &&
        form.TryGetProperty("attachments",out var items)&&items.ValueKind==JsonValueKind.Array&&items.GetArrayLength()>0;
}
