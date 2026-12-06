package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.BuildWorkflow;
import dev.cloudflight.building.BuildWorkflow.Action;
import java.util.*;

public final class BuildWorkflowTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    public static void main(String[] args){
        var empty=new JsonObject();var pass=JsonParser.parseString("{\"canPrepare\":true,\"remaining\":5}").getAsJsonObject();
        check(BuildWorkflow.next("",false,empty,false,false,false,false,List.of()).action()==Action.CREATE,"first use missing create action");
        check(BuildWorkflow.next("",false,empty,false,false,false,false,List.of()).label().startsWith("开始建造"),"start entry absent before project creation");
        check(BuildWorkflow.next("ready",false,empty,false,false,false,false,List.of()).action()==Action.CHECK,"new user could skip full check");
        check(BuildWorkflow.next("ready",false,empty,false,false,false,false,List.of("背包不足")).label().equals("开始建造"),"blocked project changed the fixed start entry");
        for(boolean busy:new boolean[]{false,true}){var waiting=BuildWorkflow.next("paused",false,pass,true,false,busy,!busy,List.of());check(waiting.label().equals("继续建造")&&!waiting.enabled(),"task waiting changed controls or enabled duplicate work");}
        check(BuildWorkflow.next("ready",false,pass,false,false,false,false,List.of()).action()==Action.CHECK,"old owner/projection check reused");
        check(BuildWorkflow.next("ready",false,pass,true,false,false,false,List.of()).action()==Action.START,"passed detection had no start action");
        check(BuildWorkflow.next("paused",false,pass,true,true,false,false,List.of()).action()==Action.SHOW_CHECK,"checking could start construction");
        check(BuildWorkflow.next("shelved",false,empty,false,false,false,false,List.of()).action()==Action.CHECK,"shelved first-use project skipped detection");
        check(BuildWorkflow.next("shelved",false,pass,true,false,false,false,List.of()).action()==Action.RESUME,"shelved project cannot explicitly resume");
        check(BuildWorkflow.next("paused",false,pass,true,false,false,true,List.of()).action()==Action.MATERIALS,"unresolved craft task hidden");
        check(BuildWorkflow.next("paused",true,pass,true,false,false,false,List.of()).action()==Action.RECONCILE,"delivery was not reconciled first");
        check(!BuildWorkflow.next("paused",true,pass,true,false,false,false,List.of("原乐魂不在场")).enabled(),"pending order could move to another mount");
        check(BuildWorkflow.next("complete",false,pass,false,false,false,false,List.of()).action()==Action.CHECK,"completion button would implicitly repair");
        check(BuildWorkflow.next("complete",false,pass,true,false,false,false,List.of()).action()==Action.REPAIR,"fresh missing-block audit did not offer explicit repair");
        pass.addProperty("remaining",0);check(BuildWorkflow.next("complete",false,pass,true,false,false,false,List.of()).action()==Action.CHECK,"zero missing audit would trigger work");
        System.out.println("Passed first-use, fresh check, material recovery, original-order action and explicit repair workflow");
    }
}
