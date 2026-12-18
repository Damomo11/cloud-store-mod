"""Generate old-client API bindings from shared sources and the target's actual named API."""
import json
from pathlib import Path
import re
import shutil
from compat_symbols import Symbols


def args_of(text, start):
    depth = 1; quoted = None; escaped = False; result = []; begin = start
    i = start
    while i < len(text):
        char = text[i]
        if quoted:
            if escaped: escaped = False
            elif char == '\\': escaped = True
            elif char == quoted: quoted = None
        elif char in '\"\'': quoted = char
        elif char in '([{': depth += 1
        elif char in ')]}':
            depth -= 1
            if depth == 0:
                result.append(text[begin:i].strip()); return result, i
        elif char == ',' and depth == 1: result.append(text[begin:i].strip()); begin = i+1
        i += 1
    raise ValueError('Unclosed generated call')


def calls(text, token, change):
    offset = 0
    while (position := text.find(token, offset)) >= 0:
        values, end = args_of(text, position+len(token))
        replacement = change(values)
        text = text[:position] + replacement + text[end+1:]
        offset = position+len(replacement)
    return text


def reflection_map(mapping, sources):
    used = set(re.findall(r'"([A-Za-z_$][A-Za-z0-9_$]*)"',sources))
    classes = set(re.findall(r'net\.minecraft\.[A-Za-z0-9_.$]+|com\.mojang\.[A-Za-z0-9_.$]+',sources))
    # Reflection only needs the symbols actually referenced by this controller.
    result = {'classes': {}, 'methods': {}, 'fields': {}}
    owner = None
    for line in mapping.read_text().splitlines()[1:]:
        values = line.split('\t')
        if values[0] == 'c':
            owner = values[2].replace('/','.')
            named = values[3].replace('/','.')
            if named in classes: result['classes'][named] = owner
        elif len(values) >= 6 and values[1] in ('m','f') and values[5] in used:
            if values[1] == 'f': result['fields'][owner+'#'+values[5]] = values[4]
            else:
                descriptor=values[2];count=0;i=1
                while descriptor[i]!=')':
                    while descriptor[i]=='[': i+=1
                    if descriptor[i]=='L': i=descriptor.index(';',i)+1
                    else: i+=1
                    count+=1
                result['methods'].setdefault(owner+'#'+values[5]+'#'+str(count),[])
                key=owner+'#'+values[5]+'#'+str(count)
                if values[4] not in result['methods'][key]:result['methods'][key].append(values[4])
    return result


def prepare(source_root, game, output, classpath, mapping, release_version='0.10.0'):
    root = Path(__file__).resolve().parent
    symbols = Symbols(classpath)
    java = output / 'src/main/java';resources = output / 'src/main/resources'
    shutil.rmtree(java,ignore_errors=True);java.mkdir(parents=True)
    old_input = not symbols.has('net.minecraft.client.input.KeyEvent')
    old_pose = 'Matrix3x2' not in symbols.method('net.minecraft.client.gui.GuiGraphics','pose')[1]
    old_identifier = not symbols.has('net.minecraft.resources.Identifier')
    deferred = symbols.method('net.minecraft.client.gui.GuiGraphics','setTooltipForNextFrame') is not None
    button_render = 'renderContents' if symbols.method('net.minecraft.client.gui.components.AbstractButton','renderContents') else 'renderWidget'
    for path in (source_root/'src/main/java').rglob('*.java'):
        rel = path.relative_to(source_root/'src/main/java')
        # The warehouse cart uses the same two pure recipe planners without installing the builder.
        if '/building/' in '/'+str(rel) and rel.name not in ('BuildMaterialPlan.java','BuildCraftDependencies.java'):
            continue
        if rel.name in ('GhastBuildFeature.java','BuildMouseMixin.java','BuildKeyboardMixin.java','GhastMiningGuardMixin.java','GhastProjectionWorldMixin.java','HubBuildRecords.java','BuildCloudArchive.java','BuildCloudEvents.java','HubConstruction.java','HubProjectSync.java','BuildSettings.java') or rel.name.startswith(('Legacy','NativePrinter')):
            continue
        s = path.read_text()
        s = s.replace('GuiGraphicsExtractor','GuiGraphics').replace('extractWidgetRenderState','renderWidget').replace('extractRenderState','render').replace('extractBackground','renderBackground').replace('extractContents',button_render).replace('extractImage','renderImage')
        if not symbols.has('net.minecraft.client.player.ClientInput'):s=s.replace('ClientInput','Input')
        s = s.replace('g.text(', 'g.drawString(').replace('graphics.text(', 'graphics.drawString(').replace('g.item(', 'g.renderItem(').replace('g.itemDecorations(', 'g.renderItemDecorations(')
        s = s.replace('addClientSystemMessage(', 'addMessage(').replace('handleContainerInput','handleInventoryMouseClick').replace('ContainerInput','ClickType')
        s = s.replace('net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper','net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper').replace('KeyMappingHelper.','KeyBindingHelper.').replace('registerKeyMapping(', 'registerKeyBinding(')
        s = s.replace('net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback','net.fabricmc.fabric.api.client.rendering.v1.TooltipComponentCallback')
        if not symbols.method('net.fabricmc.fabric.api.client.screen.v1.Screens','getWidgets'): s=s.replace('Screens.getWidgets(', 'Screens.getButtons(')
        if old_identifier:
            s = re.sub(r'\bIdentifier\b','ResourceLocation',s).replace('.identifier()', '.location()')
        if not symbols.has('net.minecraft.util.Util'): s=s.replace('net.minecraft.util.Util','net.minecraft.Util')
        if '/mixin/' in '/'+str(rel): s=s.replace('remap=false','remap=true')
        if old_pose:
            s=s.replace('.pushMatrix()','.pushPose()').replace('.popMatrix()','.popPose()')
            s=calls(s,'g.pose().translate(',lambda a:'g.pose().translate('+','.join(a+['0'] if len(a)==2 else a)+')')
            s=calls(s,'g.pose().scale(',lambda a:'g.pose().scale('+','.join([a[0],a[0],'1'] if len(a)==1 else a+['1'] if len(a)==2 else a)+')')
        if old_input:
            s=s.replace('import net.minecraft.client.input.InputWithModifiers;\n','')
            s=re.sub(r'onPress\(InputWithModifiers \w+\)', 'onPress()',s)
            s=re.sub(r'cancel.onPress\(new KeyEvent\([^)]*\)\)', 'cancel.onPress()',s)
            s=s.replace('net.minecraft.client.input.KeyEvent','dev.cloudflight.compat.LegacyKeyEvent').replace('net.minecraft.client.input.MouseButtonEvent','dev.cloudflight.compat.LegacyMouseEvent')
            s=re.sub(r'\bKeyEvent\b','LegacyKeyEvent',s);s=re.sub(r'\bMouseButtonEvent\b','LegacyMouseEvent',s)
            s=s.replace('InputConstants.getKey(event)','InputConstants.getKey(event.key(),event.scanCode())').replace('app.stopKey().matches(event)','app.stopKey().matches(event.key(),event.scanCode())')
            for name in ['onClick','onRelease']:
                s=re.sub(name+r'\(LegacyMouseEvent event(?:, boolean doubleClick)?\) \{',name+'(double mouseX,double mouseY) { var event=new dev.cloudflight.compat.LegacyMouseEvent(mouseX,mouseY);',s)
            s=s.replace('onDrag(LegacyMouseEvent event, double dx, double dy) {','onDrag(double mouseX,double mouseY,double dx,double dy) { var event=new dev.cloudflight.compat.LegacyMouseEvent(mouseX,mouseY);')
            if path.name=='HubShellScreen.java':
                s=s.replace('mouseClicked(LegacyMouseEvent event, boolean doubleClick) {','mouseClicked(double mouseX, double mouseY, int button) {').replace('super.mouseClicked(event, doubleClick)','super.mouseClicked(mouseX, mouseY, button)').replace('dropdown.click(event.x(), event.y(), event.button())','dropdown.click(mouseX, mouseY, button)')
                s=s.replace('keyPressed(LegacyKeyEvent event) {','keyPressed(int keyCode,int scanCode,int modifiers) { var event=new dev.cloudflight.compat.LegacyKeyEvent(keyCode,scanCode,modifiers);').replace('super.keyPressed(event)','super.keyPressed(keyCode,scanCode,modifiers)')
        if path.name=='WarehouseView.java' and not symbols.method('com.mojang.authlib.GameProfile','name'):
            s=s.replace('getProfile().name()', 'getProfile().getName()')
        if path.name=='FlightClient.java':
            if not symbols.has('net.minecraft.client.KeyMapping$Category'):
                s=re.sub(r'KeyMapping.Category category = KeyMapping.Category.register\([^;]+;', 'String category="key.categories.flight_console";',s)
            if not symbols.has('net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry'):
                s=s.replace('import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;','import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;')
                s=re.sub(r'HudElementRegistry.addLast\([^\n]+,\(graphics,delta\)->\{','HudRenderCallback.EVENT.register((graphics,delta)->{',s)
            if not symbols.has('net.minecraft.network.chat.ClickEvent$RunCommand'):
                s=s.replace('if (style.getClickEvent() instanceof ClickEvent.RunCommand action) commands.add(action.command());','if (style.getClickEvent()!=null && style.getClickEvent().getAction()==ClickEvent.Action.RUN_COMMAND) commands.add(style.getClickEvent().getValue());')
        if not symbols.has('net.minecraft.client.multiplayer.TransferState'):
            s=s.replace('import net.minecraft.client.multiplayer.TransferState;\n','').replace(', TransferState transfer','')
            if path.name=='AutoReconnect.java': s=calls(s,'ConnectScreen.startConnecting(',lambda a:'ConnectScreen.startConnecting('+','.join(a[:5])+')')
        if path.name=='FlightPacketMixin.java':
            if not symbols.method('net.minecraft.network.protocol.game.ClientboundSetTimePacket','gameTime'):s=s.replace('packet.gameTime()','packet.getGameTime()')
            if not symbols.method('net.minecraft.network.protocol.ping.ClientboundPongResponsePacket','time'):s=s.replace('packet.time()','packet.getTime()')
        if not symbols.method('net.minecraft.world.level.chunk.LevelChunk','getMinY'):
            s=s.replace('chunk.getMinY()', 'chunk.getMinBuildHeight()')
        if not symbols.method('net.minecraft.world.entity.LivingEntity','canGlideUsing'):
            s=s.replace('net.minecraft.world.entity.LivingEntity.canGlideUsing(stack,net.minecraft.world.entity.EquipmentSlot.CHEST)', 'stack.is(net.minecraft.world.item.Items.ELYTRA) && stack.getDamageValue()<stack.getMaxDamage()-1')
        if path.name=='FlightController.java':
            if not symbols.has('net.minecraft.client.InactivityFpsLimit'):
                s=s.replace('oldInactivityLimit=q(q(options,"inactivityFpsLimit"),"get");','oldInactivityLimit=null;')
                s='\n'.join(line for line in s.splitlines() if 'q(q(options,"inactivityFpsLimit"),"set"' not in line)+'\n'
            s=s.replace('!method.getName().equals(name)','!ClientAccess.named(method,name)')
            for obj in ['connection','mc','options']:s=re.sub(re.escape(obj)+r'.getClass\(\).get(?:Declared)?Field\("([^"]+)"\)',lambda m:'ClientAccess.findField('+obj+'.getClass(),"'+m[1]+'")',s)
            s=s.replace('level.getClass().getMethod(', 'ClientAccess.method(level.getClass(),')
            s=re.sub(r'ClientAccess.type\("([^"]+)"\).getField\("([^"]+)"\).get\(null\)',r'ClientAccess.staticField(ClientAccess.type("\1"),"\2")',s)
            s=re.sub(r'ClientAccess.type\("([^"]+)"\).getMethod\(',r'ClientAccess.method(ClientAccess.type("\1"),',s)
            if not symbols.method('net.minecraft.world.entity.player.Inventory','getSelectedSlot'):
                s=s.replace('private Object q(Object target,String name,Object...args)throws Exception{','private Object q(Object target,String name,Object...args)throws Exception{\n if(name.equals("getSelectedSlot")&&args.length==0)return ClientAccess.field(target,"selected");\n if(name.equals("setSelectedSlot")&&args.length==1){ClientAccess.findField(target.getClass(),"selected").setInt(target,((Number)args[0]).intValue());return null;}')
            if not symbols.method('net.minecraft.world.level.Level','getMaxY'):
                s=s.replace('private Object q(Object target,String name,Object...args)throws Exception{','private Object q(Object target,String name,Object...args)throws Exception{\n if(name.equals("getMaxY")&&args.length==0)return ((Number)q(target,"getMaxBuildHeight")).intValue()-1;\n if(name.equals("getMinY")&&args.length==0)return q(target,"getMinBuildHeight");')
        if not symbols.method('net.minecraft.world.entity.player.Inventory','getSelectedSlot'):
            s=s.replace('.getInventory().getSelectedSlot()', '.getInventory().selected').replace('.getInventory().setSelectedSlot(hotbar)', '.getInventory().selected=hotbar')
        if path.name=='SchematicMaterials.java' and not symbols.method('net.minecraft.world.item.component.ItemContainerContents','nonEmptyItemCopyStream'):
            s=s.replace('.nonEmptyItemCopyStream()', '.nonEmptyStream()')
        if path.name=='WarehouseItemInfo.java':
            s=s.replace('stack.set(DataComponents.UNBREAKABLE,Unit.INSTANCE)','apply(stack,"unbreakable",new JsonObject())')
            if symbols.method('net.minecraft.core.RegistryAccess','registryOrThrow') and symbols.method('net.minecraft.core.Registry','getHolder'):
                s=s.replace('.lookupOrThrow(Registries.', '.registryOrThrow(Registries.')
                s=s.replace(').get(id).flatMap', ').getHolder(id).flatMap').replace('registry.get(id.getAsInt())','registry.getHolder(id.getAsInt())')
                key_type='net.minecraft.resources.ResourceLocation' if old_identifier else 'net.minecraft.resources.Identifier'
                s=s.replace('registry.get(key).orElse(null)','registry.getHolder(net.minecraft.resources.ResourceKey.create(Registries.ENCHANTMENT,key)).orElse(null)')
            if symbols.method('net.minecraft.core.Registry','getHolder'):
                s=s.replace('DATA_COMPONENT_TYPE.get(value.getAsInt())','DATA_COMPONENT_TYPE.getHolder(value.getAsInt())')
        if not symbols.method('net.minecraft.core.Registry','getValue'):
            s=s.replace('BuiltInRegistries.ITEM.getValue(', 'BuiltInRegistries.ITEM.get(').replace('BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(', 'BuiltInRegistries.DATA_COMPONENT_TYPE.get(')
        if not deferred:
            s=s.replace('g.setComponentTooltipForNextFrame(font,tooltip,mx,my)','dev.cloudflight.compat.LegacyTooltips.queue(font,tooltip,java.util.Optional.empty(),mx,my)')
            s=s.replace('g.setTooltipForNextFrame(', 'dev.cloudflight.compat.LegacyTooltips.queue(')
            if path.name=='HubShellScreen.java':
                token='public void render(GuiGraphics g, int mx, int my, float partialTick) {'
                start=s.index(token)+len(token);_,end=args_of(s,start) if False else (None,None)
                # This method's body has balanced braces; strings only contain labels, not braces.
                depth=1;i=start
                while depth:
                    if s[i]=='{':depth+=1
                    elif s[i]=='}':depth-=1
                    i+=1
                s=s[:i-1]+'dev.cloudflight.compat.LegacyTooltips.draw(g);\n'+s[i-1:]
                s=s[:start]+'dev.cloudflight.compat.LegacyTooltips.beginFrame();\n'+s[start:]
        if path.name=='WarehouseContainerTooltip.java':
            shape=symbols.method('net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent','getHeight')
            if shape and shape[1]=='()I':s=s.replace('getHeight(Font font)','getHeight()')
            shape=symbols.method('net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent','renderImage')
            if shape and 'IIII' not in shape[1]:s=s.replace('int x, int y, int width, int height, GuiGraphics g','int x, int y, GuiGraphics g')
        out=java/rel;out.parent.mkdir(parents=True,exist_ok=True);out.write_text(s)
    for p in (root/'src/legacy/java').rglob('*.java'):
        if p.name=='LegacyTooltips.java' and deferred:continue
        out=java/p.relative_to(root/'src/legacy/java');out.parent.mkdir(parents=True,exist_ok=True);out.write_bytes(p.read_bytes())
    building=java/'dev/cloudflight/building';building.mkdir(exist_ok=True)
    (building/'GhastBuilder.java').write_text('package dev.cloudflight.building;public class GhastBuilder {public static boolean warehouseBusy(){return false;}public static void install(){}public static void pause(String reason){}public static boolean active(){return false;}}')
    (building/'BuildInput.java').write_text('package dev.cloudflight.building;public class BuildInput {public static void install(){}public static boolean canShare(net.minecraft.client.KeyMapping mapping,net.minecraft.client.KeyMapping other){return false;}}')
    (java/'dev/cloudflight/HubBuildRecords.java').write_text('package dev.cloudflight;public final class HubBuildRecords {public HubBuildRecords(FlightClient app,java.nio.file.Path root){}void tick(){}}')
    (java/'dev/cloudflight/HubConstruction.java').write_text('package dev.cloudflight;public final class HubConstruction {public HubConstruction(FlightClient app){}void tick(){}}')
    (java/'dev/cloudflight/HubProjectSync.java').write_text('package dev.cloudflight;public final class HubProjectSync {public HubProjectSync(FlightClient app,java.nio.file.Path root){}void tick(){}}')
    settings=java/'dev/cloudflight/ui/settings/BuildSettings.java'
    settings.parent.mkdir(parents=True,exist_ok=True)
    settings.write_text('package dev.cloudflight.ui.settings;import dev.cloudflight.*;import dev.cloudflight.ui.shell.*;import dev.cloudflight.ui.theme.HubTheme;import net.minecraft.client.gui.GuiGraphics;final class BuildSettings {private HubShellScreen shell;BuildSettings(FlightClient app){}void init(SettingsView settings,HubShellScreen host,int x,int y,int w,int h){shell=host;}void tick(){}void render(GuiGraphics g,int x,int y,int w,int h){HubTheme.text(g,shell.fontRenderer(),"当前客户端的自动建造暂不可用，请使用已适配的26.x与打印器",x+12,y+16,w-24,HubTheme.WARN);}}')
    message='当前客户端尚未提供已验证的乐魂打印器接口，云仓功能正常可用' if game not in ('1.21','1.21.1','1.21.2','1.21.3','1.21.4','1.21.5') else '当前游戏版本没有原版乐魂，云仓功能正常可用'
    p=java/'dev/cloudflight/ui/building/BuildView.java';p.parent.mkdir(parents=True,exist_ok=True);p.write_text('package dev.cloudflight.ui.building;import dev.cloudflight.ui.shell.*;import dev.cloudflight.ui.theme.HubTheme;import net.minecraft.client.gui.GuiGraphics;public class BuildView implements HubView {private HubShellScreen shell;public void init(HubShellScreen shell,int x,int y,int w,int h){this.shell=shell;}public void render(GuiGraphics g,int mx,int my,float delta,int x,int y,int w,int h){HubTheme.text(g,shell.fontRenderer(),"'+message+'",x+15,y+22,w-30,HubTheme.WARN);}public String statusText(){return "'+message+'";}}')
    s=(source_root/'src/main/java/dev/cloudflight/ui/assistant/GhastBuildFeature.java').read_text();s=s[:s.index('    @Override public String statusSummary')]+'''    @Override public String statusSummary(FlightClient app){return "按客户端与打印器能力启用";}
    @Override public String actionLabel(FlightClient app){return "查看兼容信息";}
    @Override public ItemStack icon(){return new ItemStack(Items.SCAFFOLDING);}
    @Override public void onPrimaryAction(HubShellScreen shell){shell.openTab(dev.cloudflight.ui.shell.NavTab.BUILDING);}
}
''';(java/'dev/cloudflight/ui/assistant/GhastBuildFeature.java').write_text(s)
    s=(source_root/'src/versions/26.1.2/java/dev/cloudflight/compat/MinecraftCompat.java').read_text()
    s='\n'.join(line for line in s.splitlines() if 'ItemStackTemplate' not in line)+'\n'
    s=s.replace('client.keymapping.v1.KeyMappingHelper','client.keybinding.v1.KeyBindingHelper').replace('KeyMappingHelper.','KeyBindingHelper.')
    (java/'dev/cloudflight/compat/MinecraftCompat.java').parent.mkdir(parents=True,exist_ok=True)
    (java/'dev/cloudflight/compat/MinecraftCompat.java').write_text(s)
    (java/'dev/cloudflight/BuildTarget.java').write_text('package dev.cloudflight;public final class BuildTarget {public static final String MINECRAFT="'+game+'";public static final String UPDATE_SOURCE="https://101.42.109.219/tsl-hub/universal/latest.json";}')
    shutil.copytree(source_root/'src/main/resources',resources,dirs_exist_ok=True)
    mixins=json.loads((resources/'muyu-flight.mixins.json').read_text());mixins['compatibilityLevel']='JAVA_21';mixins['client']=['FlightPacketMixin','ReconnectTargetMixin'];mixins['refmap']='tsl-hub-legacy-refmap.json';(resources/'muyu-flight.mixins.json').write_text(json.dumps(mixins,indent=2)+'\n')
    meta=json.loads((resources/'fabric.mod.json').read_text());meta['version']=release_version;meta['depends']['minecraft']=game;meta['depends']['java']='>=21';meta.pop('jars',None);(resources/'fabric.mod.json').write_text(json.dumps(meta,indent=2)+'\n')
    all_sources='\n'.join(p.read_text() for p in java.rglob('*.java'))
    aliases=reflection_map(mapping,all_sources)
    (resources/'assets/flight_console/reflection-map.json').write_text(json.dumps(aliases,separators=(',',':'))+'\n')
    return {'oldInput':old_input,'oldPose':old_pose,'deferredTooltip':deferred,'oldIdentifier':old_identifier}
