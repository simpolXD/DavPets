package com.abyssaldominion.pets.command;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.*;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.suite.RpgMessages;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

public final class AdminCommand implements CommandExecutor,TabCompleter {
 private static final List<String> SUBCOMMANDS=List.of("reload","give","take","xp","egg","activate","deactivate","list","slots","validate","version","help","tiering","convertegg");
 private final AbyssalPetsPlugin plugin;private final PetService service;private final Messages messages;
 public AdminCommand(AbyssalPetsPlugin plugin,PetService service){this.plugin=plugin;this.service=service;messages=service.messages();}
 private boolean canUse(CommandSender sender,String sub){
  if(sub.equals("version")||sub.equals("help"))return sender.hasPermission("abyssalpets."+sub);
  if(sub.equals("convertegg"))return sender.hasPermission("abyssalpets.admin.legacy-eggs");
  return sender.hasPermission("abyssalpets.admin."+sub)||sender.hasPermission("abyssalpets.admin");
 }
 public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
  String sub=args.length==0?"help":args[0].toLowerCase(Locale.ROOT);
  if(!SUBCOMMANDS.contains(sub)){messages.sendRaw(sender,"invalid-command");return true;}
  if(!canUse(sender,sub)){messages.send(sender,"no-permission");return true;}
  try{
   switch(sub){
    case "version"->RpgMessages.version(sender,plugin,"Pets");
    case "help"->messages.sendRawLines(sender,messages.lines("admin-help"),Map.of());
    case "reload"->{long started=System.nanoTime();plugin.reloadAll();messages.send(sender,"reloaded",Map.of("count",Integer.toString(plugin.petManager().all().size()),"time",Long.toString((System.nanoTime()-started)/1_000_000L)));}
    case "list"->{for(Pet pet:plugin.petManager().all())sender.sendMessage(RpgMessages.message("Pets",pet.id()+" — ").append(pet.nameComponent()).append(Component.text(" · Max Tier "+pet.maxTier())).font(RpgMessages.FONT));}
    case "validate"->{var candidate=new Settings(plugin);var definitions=plugin.petManager().prepare(candidate);plugin.messages().prepare();messages.send(sender,"validate-ok",Map.of("pets",Integer.toString(definitions.pets().size())));}
    case "slots"->{Player target=args.length>=2?target(sender,args[1]):sender instanceof Player p?p:null;if(target!=null)messages.send(sender,"slots-info",Map.of("player",target.getName(),"active",Integer.toString(service.activeCount(target)),"max",Integer.toString(service.slotLimit(target))));else if(args.length<2)messages.send(sender,"not-player");}
    case "tiering"->tiering(sender,args);
    case "convertegg"->{if(args.length!=2){messages.send(sender,"usage-convertegg");break;}Player target=target(sender,args[1]);if(target!=null)service.eggs().convertLegacy(target,sender);}
    default->mutate(sender,sub,args);
   }
  }catch(IllegalArgumentException e){messages.send(sender,"operation-rejected",Map.of("reason",Objects.requireNonNullElse(e.getMessage(),"invalid input")));}
  catch(RuntimeException e){plugin.getLogger().log(java.util.logging.Level.SEVERE,"Pet administrative operation failed: "+sub,e);messages.send(sender,"operation-failed");}
  return true;
 }
 private Player target(CommandSender sender,String name){Player p=Bukkit.getPlayerExact(name);if(p==null)messages.send(sender,"invalid-player",Map.of("player",name));return p;}
 private void mutate(CommandSender sender,String sub,String[] args){
  int needed=sub.equals("xp")?4:3;if(args.length<needed){messages.sendRaw(sender,"usage-"+sub);return;}
  Player p=target(sender,args[1]);if(p==null)return;var profile=service.profile(p);if(profile==null){messages.send(sender,"loading");return;}
  if(sub.equals("xp")){
   double amount=Double.parseDouble(args[3]);if(!Double.isFinite(amount)||amount<=0||amount>service.settings().number("anti-farming.max-xp-per-award",1000)){messages.send(sender,"invalid-xp");return;}
   List<Pet> selected=Set.of("all","current").contains(args[2])?service.activePets(p):List.of(Objects.requireNonNull(service.petByInput(args[2]),"Unknown pet"));
   int changed=0;for(var pet:selected)if(service.tryGrantXp(p,pet,amount))changed++;
   if(changed==0)messages.send(sender,"xp-paused",Map.of("reason",service.progressionReason(p)));else{messages.send(sender,"xp-applied",Map.of("player",p.getName(),"count",Integer.toString(changed),"xp",EffectType.formatNumber(amount)));audit(sender,sub,p,args[2]);}return;
  }
  if(sub.equals("deactivate")&&args[2].equals("all")){service.deactivateAll(p,true);messages.send(sender,"admin-done",Map.of("player",p.getName(),"pet","all"));return;}
  Pet pet=service.petByInput(args[2]);if(pet==null){messages.send(sender,"invalid-pet",Map.of("pet",args[2]));return;}
  var vars=Map.of("player",p.getName(),"pet",pet.name(),"pet_id",pet.id());
  switch(sub){
   case "give"->{int tier=args.length>=4?Integer.parseInt(args[3]):1;if(tier<1||tier>pet.maxTier())throw new IllegalArgumentException("Tier must be 1.."+pet.maxTier());var result=service.adopt(p,pet,tier,0);if(result==PetService.AdoptResult.NEW||result==PetService.AdoptResult.UPDATED){messages.send(sender,"gave-pet",Map.of("player",p.getName(),"pet",pet.name(),"pet_id",pet.id(),"tier",Integer.toString(tier)));audit(sender,sub,p,pet.id());}else messages.send(sender,"operation-rejected",Map.of("reason",result.name()));}
   case "take"->{if(!profile.hasPet(pet.id())){messages.send(sender,"doesnt-have-pet",vars);return;}service.removePet(p,pet);messages.send(sender,"took-pet",vars);audit(sender,sub,p,pet.id());}
   case "egg"->{int tier=args.length>=4?Integer.parseInt(args[3]):1;if(tier<1||tier>pet.maxTier())throw new IllegalArgumentException("Tier must be 1.."+pet.maxTier());service.giveEgg(p,pet,tier,0);messages.send(sender,"egg-requested",vars);audit(sender,"egg-request",p,pet.id());}
   case "activate","deactivate"->{boolean changed=sub.equals("activate")?service.activate(p,pet,true):service.deactivate(p,pet,true);messages.send(sender,changed?"admin-done":"skill-unavailable",vars);if(changed)audit(sender,sub,p,pet.id());}
   default->messages.send(sender,"invalid-command");
  }
 }
 private void tiering(CommandSender sender,String[] args){
  if(args.length!=3||!Set.of("on","off","reset","status").contains(args[2])){messages.send(sender,"usage-admin-tiering");return;}
  Player p=target(sender,args[1]);if(p==null)return;if(service.profile(p)==null){messages.send(sender,"loading");return;}
  if(!args[2].equals("status")){if(!service.adminTiering(p,args[2].equals("reset")?null:args[2].equals("on"))){messages.send(sender,"loading");return;}audit(sender,"tiering-"+args[2],p,"");}
  var profile=service.profile(p);messages.send(sender,"tiering-status",Map.of("reason",service.progressionReason(p),"preference",Boolean.toString(profile.tieringPreference()),"override",Objects.toString(profile.adminTieringOverride(),"none")));
 }
 private void audit(CommandSender actor,String action,Player target,String pet){plugin.getLogger().info("Pet admin action="+action+" actor="+actor.getName()+" target="+target.getUniqueId()+" pet="+pet);}
 public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){
  if(args.length==1)return SUBCOMMANDS.stream().filter(s->canUse(sender,s)&&s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
  if(args.length<2||!SUBCOMMANDS.contains(args[0])||!canUse(sender,args[0]))return List.of();var out=new ArrayList<String>();
  if(args.length==2&&!Set.of("reload","list","validate","version","help").contains(args[0]))for(Player p:Bukkit.getOnlinePlayers())out.add(p.getName());
  if(args.length==3){if(args[0].equals("tiering"))out.addAll(List.of("on","off","reset","status"));else if(Set.of("give","take","xp","egg","activate","deactivate").contains(args[0])){out.addAll(plugin.petManager().ids());if(args[0].equals("xp"))out.add("current");if(args[0].equals("deactivate"))out.add("all");}}
  String prefix=args[args.length-1].toLowerCase(Locale.ROOT);return out.stream().filter(s->s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
 }
}
