package dev.kimihakiwi.artprotect;

import java.util.*;

final class StackLayoutChecks {
    private static final String A="a".repeat(64), B="b".repeat(64), U="a7f2662b-277f-4f16-a180-56b21724a89c";
    private static String layout(String header,int size,String... slots){StringJoiner text=new StringJoiner("\n").add(header);for(int i=0;i<size;i++)text.add(i<slots.length?slots[i]:"-");return text.toString();}
    private static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static void rejects(Runnable r){try{r.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Invalid state accepted");}
    static void run(){
        String header="regroup-v1:layout-v1:minecraft:chest", before=layout(header,27,A+":64",B+":1"), after=layout(header,27,A+":32",A+":32",B+":1");
        require(StackLayout.compatible(before,after),"split conservation");
        require(StackLayout.compatible(after,before),"merge conservation");
        require(!StackLayout.compatible(before,layout(header,27,A+":63",B+":1")),"withdrawal rejected");
        require(!StackLayout.compatible(before,layout(header,27,A+":65",B+":1")),"deposit rejected");
        require(!StackLayout.compatible(before,layout(header,27,A+":64",A+":1")),"metadata difference rejected");
        require(!StackLayout.compatible(before,layout("regroup-v1:layout-v1:minecraft:barrel",27,A+":64",B+":1")),"block change rejected");
        require(StackLayout.parse(after).encode().equals(after),"canonical round trip");
        require(StackLayout.parse(after).totals().equals(Map.of(A,64,B,1)),"totals exact");
        rejects(()->StackLayout.parse(layout(header,27,A+":0")));
        rejects(()->StackLayout.parse(layout(header,27,A+":100")));
        rejects(()->StackLayout.parse(layout(header,27,A+":01")));
        rejects(()->StackLayout.parse(layout(header,26,A+":1")));
        rejects(()->StackLayout.parse(layout(header,27,"unknown:1")));
        String player="player-layout-v1:"+U+":"+A;
        String playerBefore=layout(player,36,A+":32",A+":32"),playerAfter=layout(player,36,B+":1",A+":64");
        require(!StackLayout.compatible(playerBefore,playerAfter),"player grants refused");
        require(StackLayout.compatible(playerBefore,layout(player,36,A+":64")),"player merge");
        require(SubjectRepair.subject(playerBefore).equals(UUID.fromString(U)),"UUID isolation");
        require(!StackLayout.compatible(playerBefore,layout(player.replace(U,UUID.randomUUID().toString()),36,A+":64")),"other player refused");
        String frame="frame-rotation-v1:"+U+":ITEM_FRAME:NORTH:true:1.0:"+A;
        require(SubjectRepair.frameCompatible(frame+"\nNONE",frame+"\nCLOCKWISE"),"frame rotation");
        require(!SubjectRepair.frameCompatible(frame+"\nNONE",frame.replace(A,B)+"\nCLOCKWISE"),"frame item change rejected");
        rejects(()->SubjectRepair.frameCompatible(frame+"\nNONE",frame+"\nUNDEFINED"));
        require(!SubjectRepair.frameCompatible(frame+"\nNONE",frame.replace("NORTH","SOUTH")+"\nCLOCKWISE"),"facing change rejected");
    }
    public static void main(String[] args){run();System.out.println("21 stack/subject checks passed");}
}
