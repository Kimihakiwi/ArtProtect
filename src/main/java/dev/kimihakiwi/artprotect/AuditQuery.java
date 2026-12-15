package dev.kimihakiwi.artprotect;

public record AuditQuery(String id, String node, String world, String actor, String action,
                         String target, long since, Integer x, Integer y, Integer z,
                         int radius, int limit, int offset, String evidence, Bounds bounds, ItemFilter itemFilter) {
    public record Bounds(int minX,int minY,int minZ,int maxX,int maxY,int maxZ){
        public Bounds{
            if(minX>maxX||minY>maxY||minZ>maxZ)throw new IllegalArgumentException("Invalid selection bounds");
            if((long)maxX-minX>512||(long)maxY-minY>512||(long)maxZ-minZ>512)throw new IllegalArgumentException("Selection exceeds 513 blocks on an axis");
        }
    }
    public AuditQuery(String id,String node,String world,String actor,String action,String target,long since,Integer x,Integer y,Integer z,int radius,int limit,int offset,String evidence,Bounds bounds){
        this(id,node,world,actor,action,target,since,x,y,z,radius,limit,offset,evidence,bounds,null);
    }
    public AuditQuery(String id,String node,String world,String actor,String action,String target,long since,Integer x,Integer y,Integer z,int radius,int limit,int offset,String evidence){
        this(id,node,world,actor,action,target,since,x,y,z,radius,limit,offset,evidence,null);
    }
    public AuditQuery(String id,String node,String world,String actor,String action,String target,long since,Integer x,Integer y,Integer z,int radius,int limit,int offset){
        this(id,node,world,actor,action,target,since,x,y,z,radius,limit,offset,null);
    }
    public AuditQuery {
        if(bounds!=null&&(x!=null||world==null||world.isBlank()))throw new IllegalArgumentException("Selection requires a world without radius coordinates");
        if(evidence!=null&&(evidence.isBlank()||evidence.length()>128))throw new IllegalArgumentException("Invalid evidence filter");
        if (since < 0 || radius < 0 || radius > 256 || limit < 1 || limit > 200 || offset < 0 || offset > 100_000)
            throw new IllegalArgumentException("Invalid lookup range");
        if ((x == null || y == null || z == null) && (x != null || y != null || z != null))
            throw new IllegalArgumentException("All coordinates are required");
    }
}
