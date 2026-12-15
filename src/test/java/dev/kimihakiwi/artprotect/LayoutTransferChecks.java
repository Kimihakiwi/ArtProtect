package dev.kimihakiwi.artprotect;

import java.util.*;

final class LayoutTransferChecks {
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64);
    private static String layout(String header,String... slots){
        StringJoiner text=new StringJoiner("\n").add(header);
        for(int i=0;i<27;i++)text.add(i<slots.length?slots[i]:"-");
        return text.toString();
    }
    private static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
    static void run(){
        String chest="layout-v1:minecraft:chest[facing=north,type=single,waterlogged=false]";
        String old=layout(chest,A,B,A),permutation=layout(chest,B,A,"-",A);
        require(ContainerLayout.compatible(old,permutation),"permutation");
        require(!ContainerLayout.compatible(old,layout(chest,B,A)),"missing stack");
        require(!ContainerLayout.compatible(old,layout(chest,A,B,A,A)),"extra stack");
        require(!ContainerLayout.compatible(old,layout(chest,A,C,A)),"changed stack");
        require(!ContainerLayout.compatible(old,layout("layout-v1:minecraft:barrel",B,A,A)),"block changed");
        try{ContainerLayout.compatible(old,layout(chest,A,"wrong",A));throw new AssertionError("invalid fingerprint");}catch(IllegalArgumentException expected){}
        try{ContainerLayout.compatible(old,"layout-v1:minecraft:chest");throw new AssertionError("invalid slot count");}catch(IllegalArgumentException expected){}
        record Stack(String hash,int identity){}
        Stack first=new Stack(A,1),second=new Stack(B,2),third=new Stack(A,3);
        List<Stack> live=new ArrayList<>(Collections.nCopies(27,null));live.set(0,first);live.set(1,second);live.set(2,third);
        java.util.function.Function<Stack,String> key=stack->stack==null?"-":stack.hash();
        List<Stack> reordered=ContainerLayout.reorder(live,key,permutation);
        require(reordered.get(0)==second&&reordered.get(1)==first&&reordered.get(2)==null&&reordered.get(3)==third,"same live objects");
        require(live.get(0)==first&&live.get(1)==second,"original input untouched");
        try{ContainerLayout.reorder(live,key,layout(chest,A,B,A,A));throw new AssertionError("new stack");}catch(IllegalStateException expected){}
        try{ContainerLayout.reorder(live,key,layout(chest,A,B));throw new AssertionError("lost stack");}catch(IllegalStateException expected){}
        require(TransferObserver.plausible(1,0,1),"source already debited");
        require(TransferObserver.plausible(3,-2,2),"observed source debit");
        require(!TransferObserver.plausible(3,-1,2),"inconsistent deltas");
        require(!TransferObserver.plausible(3,0,0),"no destination gain");
        require(!TransferObserver.plausible(3,0,4),"gain exceeds request");
        require(!TransferObserver.plausible(3,1,1),"source increased");
        require(!TransferObserver.plausible(0,0,1),"invalid request");
    }
    public static void main(String[] args){run();System.out.println("18 layout/transfer checks passed");}
}
