package com.abyssaldominion.pets.text;
import com.abyssaldominion.pets.pet.Pet;import java.util.*;import java.util.regex.*;
import net.kyori.adventure.key.Key;import net.kyori.adventure.text.Component;import net.kyori.adventure.text.format.*;import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
/** Only server-authored literal template spans are formatted. Values are inert components. */
public final class Text {
 private static final Pattern TOKEN=Pattern.compile("%([a-zA-Z0-9_]+)%"),FORMAT=Pattern.compile("(?i)[&§](?:#[0-9a-f]{6}|x(?:[&§][0-9a-f]){6}|[0-9a-fk-or])");
 private static final LegacyComponentSerializer LEGACY=LegacyComponentSerializer.builder().character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build();
 private static boolean smallCaps,gradient=true;private static List<String> global=List.of("#4FD1C5","#8B5CF6");private Text(){}
 public static void configure(boolean small,boolean grad,List<String> colors){smallCaps=small;gradient=grad;global=colors==null||colors.isEmpty()?List.of("#4FD1C5","#8B5CF6"):List.copyOf(colors);}
 public static Component template(String input,Map<String,Component> values){
  input=Objects.requireNonNullElse(input,"");var builder=Component.text().font(Key.key("minecraft:default")).decoration(TextDecoration.ITALIC,false).decoration(TextDecoration.BOLD,false);var m=TOKEN.matcher(input);int last=0;
  while(m.find()){builder.append(literal(input.substring(last,m.start())));builder.append(values.getOrDefault(m.group(1),Component.text(m.group())));last=m.end();}builder.append(literal(input.substring(last)));return builder.build();
 }
 private static Component literal(String text){return LEGACY.deserialize(text.replace('§','&')).decoration(TextDecoration.ITALIC,false);}
 public static Component color(String input){return color(input,Map.of());}public static Component color(String input,Map<String,String> values){var safe=new HashMap<String,Component>();values.forEach((k,v)->safe.put(k,Component.text(Objects.requireNonNullElse(v,""))));return template(input,safe);}public static Component color(String input,Map<String,String> values,List<String> ignored){return color(input,values);}
 public static List<Component> color(List<String> lines,Map<String,String> values){return lines.stream().map(s->color(s,values)).toList();}public static Component rawColor(String input){return color(input);}public static Component rawColor(String input,Map<String,String> values){return color(input,values);}
 public static String applyPlaceholders(String input,Map<String,String> values){var m=TOKEN.matcher(Objects.requireNonNullElse(input,""));var out=new StringBuilder();while(m.find())m.appendReplacement(out,Matcher.quoteReplacement(values.getOrDefault(m.group(1),m.group())));m.appendTail(out);return out.toString();}
 public static String strip(String input){return FORMAT.matcher(Objects.requireNonNullElse(input,"")).replaceAll("");}
 public static String smallCapsPlain(String input){String from="abcdefghijklmnopqrstuvwxyz",to="ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";StringBuilder b=new StringBuilder();for(char c:strip(input).toCharArray()){int i=from.indexOf(Character.toLowerCase(c));b.append(smallCaps&&i>=0?to.charAt(i):c);}return b.toString();}
 public static Component petName(Pet pet){
  String text=smallCapsPlain(pet.name());var colors=(pet.gradient().isEmpty()?global:pet.gradient()).stream().map(TextColor::fromHexString).toList();int[] cps=text.codePoints().toArray();var out=Component.text().font(Key.key("minecraft:default")).decoration(TextDecoration.ITALIC,false).decoration(TextDecoration.BOLD,pet.bold());
  for(int i=0;i<cps.length;i++){double p=cps.length<=1?0:i/(cps.length-1d);double scaled=p*(colors.size()-1);int index=Math.min(colors.size()-2,(int)scaled);double f=scaled-index;TextColor a=colors.get(index),b=colors.get(index+1);TextColor color=gradient?TextColor.color((int)Math.round(a.red()+(b.red()-a.red())*f),(int)Math.round(a.green()+(b.green()-a.green())*f),(int)Math.round(a.blue()+(b.blue()-a.blue())*f)):NamedTextColor.AQUA;out.append(Component.text(new String(Character.toChars(cps[i])),color));}return out.build();
 }
}
