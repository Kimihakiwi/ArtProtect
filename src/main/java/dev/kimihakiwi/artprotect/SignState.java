package dev.kimihakiwi.artprotect;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.DyeColor;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;

final class SignState {
    private static final MiniMessage CODEC=MiniMessage.miniMessage();
    record Face(DyeColor color,boolean glowing,List<Component> lines){}
    record State(String blockData,String pdc,boolean waxed,List<Face> faces){}
    private SignState(){}
    static String capture(Sign sign)throws IOException{
        StringBuilder data=new StringBuilder("sign-v1\n").append(sign.getBlockData().getAsString()).append('\n')
            .append(fingerprint(sign.getPersistentDataContainer().serializeToBytes())).append('\n').append(sign.isWaxed());
        for(Side side:Side.values()){
            var face=sign.getSide(side);
            data.append('\n').append(face.getColor().name()).append('\n').append(face.isGlowingText());
            for(int i=0;i<4;i++){
                Component line=face.line(i);
                String encoded=CODEC.serialize(line);
                if(!CODEC.deserialize(encoded).equals(line))throw new IllegalArgumentException("Unsupported sign component");
                data.append('\n').append(Base64.getEncoder().encodeToString(encoded.getBytes(StandardCharsets.UTF_8)));
            }
        }
        if(data.length()>8192)throw new IllegalArgumentException("Sign state exceeds record limit");
        return data.toString();
    }
    private static String fingerprint(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static State parse(String data){
        String[] parts=data.split("\n",-1);
        if(parts.length!=16||!parts[0].equals("sign-v1")||!parts[2].matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid sign state");
        List<Face> faces=new ArrayList<>();
        for(int offset=4;offset<16;offset+=6){
            List<Component> lines=new ArrayList<>();
            for(int i=offset+2;i<offset+6;i++)lines.add(CODEC.deserialize(new String(Base64.getDecoder().decode(parts[i]),StandardCharsets.UTF_8)));
            faces.add(new Face(DyeColor.valueOf(parts[offset]),bool(parts[offset+1]),List.copyOf(lines)));
        }
        return new State(parts[1],parts[2],bool(parts[3]),List.copyOf(faces));
    }
    private static boolean bool(String value){
        if(!value.equals("true")&&!value.equals("false"))throw new IllegalArgumentException("Invalid sign boolean");
        return Boolean.parseBoolean(value);
    }
    static boolean compatible(String expected,String desired){
        State a=parse(expected),b=parse(desired);
        return a.blockData().equals(b.blockData())&&a.pdc().equals(b.pdc());
    }
    static boolean matches(Sign sign,String expected,String desired)throws IOException{
        return compatible(expected,desired)&&capture(sign).equals(expected);
    }
    static void apply(Sign sign,String desired)throws IOException{
        State state=parse(desired);
        if(!sign.getBlockData().getAsString().equals(state.blockData())||!fingerprint(sign.getPersistentDataContainer().serializeToBytes()).equals(state.pdc()))throw new IllegalStateException("Sign block data changed");
        for(int i=0;i<Side.values().length;i++){
            var face=sign.getSide(Side.values()[i]);Face saved=state.faces().get(i);
            face.setColor(saved.color());face.setGlowingText(saved.glowing());
            for(int line=0;line<4;line++)face.line(line,saved.lines().get(line));
        }
        sign.setWaxed(state.waxed());
        if(!sign.update(false,false))throw new IllegalStateException("Sign update refused");
    }
}
