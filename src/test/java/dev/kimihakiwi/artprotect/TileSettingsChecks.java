package dev.kimihakiwi.artprotect;

final class TileSettingsChecks {
    private static int checks;
    private static void check(boolean value){if(!value)throw new AssertionError("check "+checks);checks++;}
    private static void reject(Runnable test){try{test.run();throw new AssertionError("invalid state accepted");}catch(IllegalArgumentException expected){checks++;}}
    static void run(){
        checks=0;
        String hash="a".repeat(64),other="b".repeat(64);
        String crafter="minecraft:crafter[crafting=false,orientation=north_up,triggered=false]";
        String lectern="minecraft:lectern[facing=north,has_book=true,powered=false]";
        var a=new TileSettings.State("crafter",crafter,hash,0,511);
        var b=new TileSettings.State("crafter",crafter,hash,511,511);
        var c=new TileSettings.State("lectern",lectern,hash,0,3);
        var d=new TileSettings.State("lectern",lectern,hash,3,3);
        check(TileSettings.parse(a.encode()).equals(a));check(TileSettings.parse(d.encode()).equals(d));
        check(TileSettings.compatible(a.encode(),b.encode()));check(TileSettings.compatible(c.encode(),d.encode()));
        check(!TileSettings.compatible(a.encode(),c.encode()));
        check(!TileSettings.compatible(c.encode(),new TileSettings.State("lectern",lectern,other,0,3).encode()));
        check(!TileSettings.compatible(c.encode(),new TileSettings.State("lectern",lectern,hash,0,4).encode()));
        check(!TileSettings.compatible(c.encode(),new TileSettings.State("lectern",lectern.replace("north","south"),hash,0,3).encode()));
        reject(()->new TileSettings.State("crafter",crafter,hash,512,511));
        reject(()->new TileSettings.State("lectern",lectern,hash,-1,3));
        reject(()->new TileSettings.State("lectern",lectern,hash,4,3));
        reject(()->new TileSettings.State("crafter",crafter,hash,0,7));
        reject(()->new TileSettings.State("lectern",lectern,"bad",0,3));
        reject(()->TileSettings.parse(a.encode()+"\n"));
        reject(()->TileSettings.parse(a.encode().replace("\n0\n","\n00\n")));
    }
    public static void main(String[] args){run();System.out.println(checks+" tile settings checks passed");}
}
