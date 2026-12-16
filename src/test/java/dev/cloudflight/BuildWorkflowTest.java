package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.BuildWorkflow;
import dev.cloudflight.building.BuildWorkflow.Action;
import java.util.*;

public final class BuildWorkflowTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    public static void main(String[] args){
        var empty=new JsonObject();var pass=JsonParser.parseString("{\"canPrepare\":true,\"remaining\":5}").getAsJsonObject();
        var create=BuildWorkflow.next("",false,empty,false,false,false,false,List.of());
        check(create.action()==Action.CREATE&&create.enabled()&&create.label().contains("创建")||create.label().contains("新建"),"first use missing clear create action");
        check(BuildWorkflow.next("ready",false,empty,false,false,false,false,List.of()).action()==Action.CHECK,"new user could skip full check");
        var blocked=BuildWorkflow.next("ready",false,empty,false,false,false,false,List.of("背包不足"));
        check(blocked.action()==Action.CHECK&&blocked.label().contains("条件"),"blocked project did not explain unmet condition");
        var busy=BuildWorkflow.next("paused",false,pass,true,false,true,false,List.of());
        check(busy.action()==Action.MATERIALS&&!busy.enabled(),"busy material work allowed duplicate start");
        var pendingMat=BuildWorkflow.next("paused",false,pass,true,false,false,true,List.of());
        check(pendingMat.action()==Action.MATERIALS&&pendingMat.enabled()&&pendingMat.label().contains("核对"),"pending craft task missing reconcile label");
        check(BuildWorkflow.next("ready",false,pass,false,false,false,false,List.of()).action()==Action.CHECK,"old owner/projection check reused");
        check(BuildWorkflow.next("ready",false,pass,true,false,false,false,List.of()).action()==Action.START,"passed detection had no start action");
        check(BuildWorkflow.next("ready",false,pass,true,false,false,false,List.of()).hint().contains("用料不足"),"start action lost shortage pause guidance");
        check(BuildWorkflow.next("paused",false,pass,true,true,false,false,List.of()).action()==Action.SHOW_CHECK,"checking could start construction");
        check(BuildWorkflow.next("shelved",false,empty,false,false,false,false,List.of()).action()==Action.CHECK,"shelved first-use project skipped detection");
        check(BuildWorkflow.next("shelved",false,pass,true,false,false,false,List.of()).action()==Action.RESUME,"shelved project cannot explicitly resume");
        var resume=BuildWorkflow.next("paused",true,pass,true,false,false,false,List.of());
        check(resume.action()==Action.RESUME&&resume.enabled()&&resume.label().equals("继续自动建造"),"an old withdrawal still requires a separate action");
        check(!BuildWorkflow.next("paused",true,pass,true,false,false,false,List.of("原乐魂不在场")).enabled(),"pending order could move to another mount");
        check(BuildWorkflow.next("complete",false,pass,false,false,false,false,List.of()).action()==Action.CHECK,"completion button would implicitly repair");
        check(BuildWorkflow.next("complete",false,pass,true,false,false,false,List.of()).action()==Action.REPAIR,"fresh missing-block audit did not offer explicit repair");
        pass.addProperty("remaining",0);check(BuildWorkflow.next("complete",false,pass,true,false,false,false,List.of()).action()==Action.CHECK,"zero missing audit would trigger work");
        System.out.println("Passed first-use, honest next-step, material recovery, original-order action and explicit repair workflow");
    }
}
