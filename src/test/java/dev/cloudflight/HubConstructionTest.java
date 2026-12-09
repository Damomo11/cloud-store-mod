package dev.cloudflight;

import com.google.gson.JsonObject;

/** A pending QQ change remains visible until that QQ confirms, without any network or game. */
public final class HubConstructionTest {
    public static void main(String[] args)throws Exception{
        var client=new HubConstruction(null);
        var code=HubConstruction.class.getDeclaredField("code");code.setAccessible(true);code.set(client,"12ABCDEF");
        var expires=HubConstruction.class.getDeclaredField("codeExpiresAt");expires.setAccessible(true);
        expires.setLong(client,System.currentTimeMillis()-1000);
        if(!client.code().isEmpty())throw new AssertionError("Expired binding code is still available to copy");
        expires.setLong(client,System.currentTimeMillis()+600000);
        var candidate=HubConstruction.class.getDeclaredField("candidate");candidate.setAccessible(true);candidate.set(client,"123456789");
        var accept=HubConstruction.class.getDeclaredMethod("acceptPreferences",JsonObject.class);accept.setAccessible(true);
        for(String qq:new String[]{"","987654321"}){
            var prefs=new JsonObject();prefs.addProperty("qq",qq);accept.invoke(client,prefs);
            if(!client.code().equals("12ABCDEF")||!client.candidate().equals("123456789"))throw new AssertionError("Refreshing the old binding erased the new QQ's confirmation code");
        }
        var confirmed=new JsonObject();confirmed.addProperty("qq","123456789");accept.invoke(client,confirmed);
        if(!client.code().isEmpty()||!client.candidate().isEmpty())throw new AssertionError("Confirmed binding kept an obsolete confirmation code");
        System.out.println("Passed pending QQ binding changes, old-account refresh and matching confirmation without a game or network");
    }
}
