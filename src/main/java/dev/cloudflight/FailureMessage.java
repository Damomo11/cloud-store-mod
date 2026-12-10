package dev.cloudflight;

import java.util.Collections;
import java.util.IdentityHashMap;

final class FailureMessage {
    static String describe(Throwable error){
        var seen=Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());
        String fallback="未知异常";
        for(var cause=error;cause!=null && seen.add(cause);cause=cause.getCause()){
            fallback=cause.getClass().getSimpleName();
            if(fallback.isEmpty())fallback=cause.getClass().getName();
            if(cause instanceof java.lang.reflect.InvocationTargetException && cause.getCause()!=null)continue;
            String message=cause.getMessage();
            if(message!=null && !message.isBlank() && !message.strip().equalsIgnoreCase("null"))return message;
        }
        return fallback;
    }
}
