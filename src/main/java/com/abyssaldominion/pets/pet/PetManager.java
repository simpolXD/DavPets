package com.abyssaldominion.pets.pet;
import com.abyssaldominion.pets.AbyssalPetsPlugin;import com.abyssaldominion.pets.config.Settings;
import java.nio.file.*;import java.util.*;import org.bukkit.configuration.file.YamlConfiguration;
public final class PetManager {
 public static final List<String> BUNDLED=List.of("shadowfang","netherclaw","azrath","vorthak","drakon","fenrir","ragnarok","zephyros","nocturn","valdris");
 public static final Set<String> LEGACY=Set.of("cat","phantom","blaze","axolotl","soul_wisp","iron_golem","turtle","abyss_leviathan","ender_dragon","wolf","fox","guardian","rabbit","frost_fox","dolphin","enderman","wither_skeleton","owl","panda","bee");
 public record Candidate(Map<String,Pet> pets,Map<String,String> aliases){}
 private final AbyssalPetsPlugin plugin;private Map<String,Pet> pets=Map.of();private Map<String,String> aliases=Map.of();
 public PetManager(AbyssalPetsPlugin plugin){this.plugin=plugin;}
 public void seedDefaults(){try{
  Path dir=plugin.getDataFolder().toPath().resolve("pets");Files.createDirectories(dir);
  try(var paths=Files.walk(dir,4)){if(paths.anyMatch(p->Files.isRegularFile(p)&&LEGACY.contains(p.getFileName().toString().replaceFirst("\\.yml$",""))))throw new IllegalArgumentException("Deprecated built-in definitions detected: use stopped-server tools/migrate.py first. No files changed.");}
  for(String id:BUNDLED)if(!Files.exists(dir.resolve(id+".yml")))plugin.saveResource("pets/"+id+".yml",false);
  if(!Files.exists(dir.resolve("_example.yml")))plugin.saveResource("pets/_example.yml",false);
  if(!Files.exists(plugin.getDataFolder().toPath().resolve("aliases.yml")))plugin.saveResource("aliases.yml",false);
 }catch(Exception e){throw new IllegalArgumentException("Cannot prepare default definitions: "+e.getMessage(),e);}}
 public Candidate prepare(Settings settings){try{
  var found=new LinkedHashMap<String,Pet>();Path root=plugin.getDataFolder().toPath().resolve("pets");
  try(var walk=Files.walk(root,4)){var files=walk.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)&&p.toString().endsWith(".yml")).filter(p->{for(Path segment:root.relativize(p))if(segment.toString().startsWith("_"))return false;return true;}).sorted().toList();if(files.size()>1024)throw new IllegalArgumentException("Too many pet files");
   for(Path p:files){if(Files.size(p)>128000)throw new IllegalArgumentException("Pet file too large: "+p.getFileName());String id=p.getFileName().toString().replaceFirst("\\.yml$","");PlayerProfile.requireId(id);if(LEGACY.contains(id))throw new IllegalArgumentException("Unmigrated legacy ID "+id);if(found.containsKey(id))throw new IllegalArgumentException("Duplicate pet ID "+id);var y=new YamlConfiguration();y.load(p.toFile());found.put(id,Pet.load(id,y,plugin.getLogger(),settings.skillMinChance(),settings.skillMaxChance(),settings.skillDefaultCooldownSeconds()));}
  }
  if(found.isEmpty())throw new IllegalArgumentException("No pet definitions");var a=new LinkedHashMap<String,String>();var y=new YamlConfiguration();y.load(plugin.getDataFolder().toPath().resolve("aliases.yml").toFile());var section=y.getConfigurationSection("aliases");if(section!=null)for(String old:section.getKeys(false)){PlayerProfile.requireId(old);String target=section.getString(old);PlayerProfile.requireId(target);if(found.containsKey(old)||!found.containsKey(target))throw new IllegalArgumentException("Alias must map a noncanonical ID directly to an existing canonical pet: "+old);a.put(old,target);}
  return new Candidate(Collections.unmodifiableMap(found),Collections.unmodifiableMap(a));
 }catch(Exception e){throw new IllegalArgumentException("Pet candidate rejected: "+e.getMessage(),e);}}
 public void install(Candidate candidate){pets=candidate.pets();aliases=candidate.aliases();}
 public void reload(){install(prepare(plugin.settings()));}
 public String resolveId(String id){if(id==null)return "";return aliases.getOrDefault(id,id);}
 public Pet pet(String id){return pets.get(resolveId(id));}public boolean exists(String id){return pet(id)!=null;}public Collection<Pet> all(){return List.copyOf(pets.values());}public List<String> ids(){return List.copyOf(pets.keySet());}public List<String> warnings(){return List.of();}
}
