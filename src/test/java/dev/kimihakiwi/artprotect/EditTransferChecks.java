package dev.kimihakiwi.artprotect;

import java.lang.reflect.Method;

final class EditTransferChecks {
    public interface Editor {
        boolean set(int x)throws TestFailure;
        int reads();
    }
    public static final class TestFailure extends Exception{}
    public static final class Delegate implements Editor {
        private int calls;
        public boolean set(int x)throws TestFailure{
            calls++;
            if(x<0)throw new TestFailure();
            return x>0;
        }
        public int reads(){return calls;}
    }
    private static void require(boolean value){if(!value)throw new AssertionError();}
    static void run()throws Throwable{
        require(TransferObserver.evidence(3,-2,2,true).equals("paired_net"));
        require(TransferObserver.evidence(3,0,2,true).equals("source_predebit_or_unseen"));
        require(TransferObserver.evidence(3,-2,2,false).isEmpty());
        require(TransferObserver.evidence(3,-1,2,true).isEmpty());
        require(TransferObserver.evidence(3,-4,4,true).isEmpty());
        require(TransferObserver.evidence(3,0,0,true).isEmpty());
        require(TransferObserver.evidence(3,1,1,true).isEmpty());
        require(TransferObserver.evidence(0,0,1,true).isEmpty());
        Delegate d=new Delegate();Method set=Editor.class.getMethod("set",int.class);
        require(Boolean.TRUE.equals(EditAuditBridge.invokeDelegate(d,set,new Object[]{1})));
        require(d.calls==1);
        require(Boolean.FALSE.equals(EditAuditBridge.invokeDelegate(d,set,new Object[]{0})));
        require(d.calls==2);
        try{EditAuditBridge.invokeDelegate(d,set,new Object[]{-1});throw new AssertionError("missing exception");}
        catch(TestFailure expected){require(d.calls==3);}
        require(EditAuditBridge.invokeDelegate(d,Editor.class.getMethod("reads"),null).equals(3));
    }
    public static void main(String[] args)throws Throwable{run();System.out.println("14 edit delegation/transfer evidence checks passed");}
}
