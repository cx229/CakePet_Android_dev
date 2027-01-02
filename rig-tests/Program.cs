using CakePet.Core;
using System.Text;
using System.Text.Json.Nodes;

// Run from the repository root with dotnet run --project rig-tests.
int total = 0;
long id = 0;
long now = 1000;
using var result = new MemoryStream();
int Call(int op, string name, Action<BinaryWriter> fields)
{
    using var request = new MemoryStream();
    using var w = new BinaryWriter(request);
    w.Write(id);
    w.Write(op);
    if (op != 0) {
        var bytes = Encoding.UTF8.GetBytes(name);
        w.Write(bytes.Length);
        w.Write(bytes);
    }
    fields(w);
    request.Position = 0;
    result.SetLength(0);
    return Bridge.Process(request,result);
}
foreach (var preset in CatTemplates.Names.Append("black-cat")) {
    var dir = preset == "black-cat" ? "rig-tests/black-cat" : "app/src/main/assets/baishu-rig";
    var root = JsonNode.Parse(File.ReadAllText(dir + "/modes.jsonc"))!.AsObject();
    var rigs = new JsonObject();
    root["rigs"] = rigs;
    if (preset != "black-cat") {
        CatTemplates.Apply(root["appearance"]!.AsObject(),preset);
        foreach (var path in Directory.GetFiles(dir + "/skeletal","*.cp3d.json"))
            rigs[Path.GetRelativePath(dir,path)] = JsonNode.Parse(File.ReadAllText(path));
    }
    id++;
    var modes = root["modes"]!.AsObject();
    var count = Call(0,"",w=>w.Write(Encoding.UTF8.GetBytes(root.ToJsonString())));
    Console.WriteLine($"{preset} {count}/{modes.Count}");
    foreach(var (name,mode) in modes) {
        if(Call(1,name,w=>{})!=1) throw new Exception("Missing mode " + name);
        if (mode!["type"]?.ToString()!="skeletal") continue;
        int kind = Call(7,name,w=>{});
        if(kind < 1 || kind > 5) throw new Exception($"Invalid profile {name} {kind}");
        var keys = mode["keyframes"]?.AsArray();
        int frames = keys?.Count ?? SkeletalMotion.Find(mode["motion"]!.ToString())!.Count;
        for(int i=0;i<frames;i++) {
            int duration = 25;
            if(keys!=null){
                var delay = keys[i]!["delay"]!;
                duration = (delay is JsonArray a ? a[0] : delay)!.GetValue<int>();
            }
            foreach(var pass in kind == 3 ? new[]{2,3} : new[]{2,3,5,6}) {
                var size = Call(pass,name,w=>{
                    w.Write(id); w.Write(i); w.Write(pass==2 ? 0 : pass==6 ? duration : duration/2); w.Write(duration);
                    w.Write(now); w.Write(now/10d); w.Write(i%2==0?1:-1); w.Write(-1f); w.Write(256);
                    if(pass==2){ w.Write(8f); w.Write(-5f); }
                });
                if(size<=4||size>=1024*1024) throw new Exception($"Invalid frame {preset} {name}/{i} {size}");
                total++;
                now+=duration/2;
            }
        }
    }
}
Console.WriteLine($"{total} draw streams OK");
