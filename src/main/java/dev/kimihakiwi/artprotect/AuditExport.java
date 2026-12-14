package dev.kimihakiwi.artprotect;

final class AuditExport {
    private AuditExport(){}
    static String quote(String text){
        StringBuilder s=new StringBuilder("\"");
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            switch(c){
                case '"'->s.append("\\\"");
                case '\\'->s.append("\\\\");
                case '\n'->s.append("\\n");
                case '\r'->s.append("\\r");
                case '\t'->s.append("\\t");
                default->{if(c<32||Character.isSurrogate(c))s.append(String.format("\\u%04x",(int)c));else s.append(c);}
            }
        }
        return s.append('"').toString();
    }
    static String json(AuditRecord r){
        return "{\"id\":"+quote(r.id())+",\"time\":"+r.time()+",\"node\":"+quote(r.node())+",\"worldId\":"+quote(r.worldId())+",\"world\":"+quote(r.worldName())
            +",\"x\":"+r.x()+",\"y\":"+r.y()+",\"z\":"+r.z()+",\"actorId\":"+quote(r.actorId())+",\"actor\":"+quote(r.actor())+",\"action\":"+quote(r.action())
            +",\"target\":"+quote(r.target())+",\"before\":"+quote(r.before())+",\"after\":"+quote(r.after())+",\"detail\":"+quote(r.detail())+",\"repairable\":"+r.repairable()+"}";
    }
}
