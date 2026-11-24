#!/usr/bin/env python3
"""Regenerate this release's owned defaults, not administrator files.
The ten-pet data table below is the source of truth for default YAML/balance output.
"""
from pathlib import Path
import yaml, shutil, json
ROOT=Path(__file__).resolve().parents[1]
R=ROOT/'src/main/resources'; P=R/'pets'; P.mkdir(parents=True,exist_ok=True)
ALIASES={'cat':'shadowfang','phantom':'shadowfang','blaze':'netherclaw','axolotl':'azrath','soul_wisp':'azrath','iron_golem':'vorthak','turtle':'vorthak','abyss_leviathan':'vorthak','ender_dragon':'drakon','wolf':'fenrir','fox':'fenrir','guardian':'ragnarok','rabbit':'zephyros','frost_fox':'zephyros','dolphin':'zephyros','enderman':'nocturn','wither_skeleton':'nocturn','owl':'nocturn','panda':'valdris','bee':'valdris'}
# Archive source defaults OUTSIDE active scanning, without deleting them.
archive=R/'legacy-definitions'; archive.mkdir(exist_ok=True)
for old in ALIASES:
    file=P/f'{old}.yml'
    if file.exists():
        if not (archive/file.name).exists(): shutil.copy2(file,archive/file.name)
        file.unlink()

def dump(path,obj): path.write_text(yaml.safe_dump(obj,sort_keys=False,allow_unicode=True),encoding='utf-8')
def skill(name,kind,cd,amount,top,trigger='melee_attack',**extra):
    d={'name':name,'description':'','type':kind,'trigger':trigger,'manual':trigger=='manual','cooldown-seconds':cd,'chance':{'min':5.0,'max':15.0},'amount':amount,'amount-max':top,'duration-seconds':3,'particle':'crit','sound':'entity_player_attack_sweep'}
    d.update(extra); return d
ROSTER=[
 ('shadowfang','Shadowfang',['#6D28D9','#C4B5FD','#F0ABFC'],False,'Assassin / Damage','iron_sword','amethyst_shard',{'damage_multiplier':'1.03 + (%tier% - 1) * 0.07 / 59'},
  {'umbral_strike':skill('Umbral Strike','damage',22,1,3,description='Bounded bonus on a successful melee strike; normal armor and protections apply.')}),
 ('netherclaw','Netherclaw',['#B91C1C','#F97316','#FDE047'],True,'Fire / Burn','blaze_powder','blaze_rod',{'fire_resistance':'0.10 + (%tier% - 1) * 0.10 / 59'},
  {'infernal_rend':skill('Infernal Rend','ignite',24,1,1.5,description='Two attributed burn pulses over three seconds; no terrain fire.',particle='flame',sound='entity_blaze_shoot')}),
 ('azrath','Azrath',['#06B6D4','#5EEAD4','#F0FDFA'],False,'Healing / Resurrection','totem_of_undying','prismarine_crystals',{'self_heal':'0.25 + (%tier% - 1) * 0.50 / 59'},
  {'soul_mend':skill('Soul Mend','heal',24,1,3,'take_damage',target='self',description='Recover bounded HP through the regain-health event flow.',particle='heart',sound='entity_experience_orb_pickup'),
   'last_covenant':skill('Last Covenant','resurrect',300,4,6,'resurrect',target='self',description='Automatic virtual totem rescue; held real totems take priority. Minimum 300s owner/instance cooldown.',particle='totem_of_undying',sound='item_totem_use')}),
 ('vorthak','Vorthak',['#64748B','#CBD5E1','#E2E8F0'],True,'Tank / Defense','shield','iron_ingot',{'damage_reduction':'0.04 + (%tier% - 1) * 0.08 / 59','knockback_resistance':'0.03 + (%tier% - 1) * 0.07 / 59'},
  {'obsidian_aegis':skill('Obsidian Aegis','ward',28,0,0,'take_damage',target='self',ward=.15,**{'ward-max':.20,'duration-seconds':4},description='Four-second damage reduction ward; all pet reductions share a 35% cap.',particle='enchant',sound='item_shield_block')}),
 ('drakon','Drakon',['#7C3AED','#D946EF','#FB7185'],True,'Dragon / AoE Damage','dragon_breath','dragon_head',{'damage_multiplier':'1.02 + (%tier% - 1) * 0.06 / 59'},
  {'dragons_ruin':skill("Dragon's Ruin",'aoe',30,2,4,radius=3.0,**{'max-targets':5},description='One pulse, radius 3 blocks, up to five individually eligible victims. No damaging cloud.',particle='dragon_breath',sound='entity_ender_dragon_flap')}),
 ('fenrir','Fenrir',['#166534','#4ADE80','#D9F99D'],False,'Hunter / Summoning','bone','bone',{'arrow_damage_multiplier':'1.03 + (%tier% - 1) * 0.07 / 59'},
  {'spectral_hunt':skill('Spectral Hunt','summon',35,1,2,'manual',**{'duration-seconds':8},description='Call up to two spirits for eight seconds. Aim at an eligible enemy; /pets skill fenrir.',particle='cloud',sound='entity_wolf_growl')}),
 ('ragnarok','Ragnarok',['#2563EB','#38BDF8','#FEF08A'],True,'Lightning / Thunder','lightning_rod','lightning_rod',{'damage_multiplier':'1.02 + (%tier% - 1) * 0.06 / 59'},
  {'storm_verdict':skill('Storm Verdict','lightning',26,1.5,3.5,description='Cosmetic lightning plus exactly one controlled attributed damage action.',particle='electric_spark',sound='entity_lightning_bolt_thunder')}),
 ('zephyros','Zephyros',['#0EA5E9','#BAE6FD','#FFFFFF'],False,'Flight / Mobility','feather','feather',{'movement_speed':'0.03 + (%tier% - 1) * 0.09 / 59','safe_fall':'0.5 + (%tier% - 1) * 1.5 / 59'},
  {'windborne':skill('Windborne','flight',45,0,0,'manual',target='self',**{'duration-seconds':3},description='Three-second flight lease. Requires abyssalpets.flight; /pets skill zephyros.',particle='cloud',sound='entity_breeze_wind_burst')}),
 ('nocturn','Nocturn',['#4338CA','#818CF8','#DDD6FE'],False,'Darkness / Debuffs','echo_shard','echo_shard',{'night_vision':'1','damage_multiplier':'1.01 + (%tier% - 1) * 0.03 / 59'},
  {'eclipse_veil':skill('Eclipse Veil','potion',27,0,0,effect='darkness',description='Three seconds of Darkness and Weakness I; cooldown prevents continuous lock.',particle='smoke',sound='entity_enderman_ambient')}),
 ('valdris','Valdris',['#D97706','#FDE68A','#FFFBEB'],True,'Divine Healing / Protection','golden_apple','gold_ingot',{'damage_reduction':'0.02 + (%tier% - 1) * 0.04 / 59','self_heal':'0.15 + (%tier% - 1) * 0.25 / 59'},
  {'divine_sanctuary':skill('Divine Sanctuary','ward',30,1,3,'take_damage',target='self',ward=.08,**{'ward-max':.15,'duration-seconds':4},description='Bounded heal and four-second ward. Never grants resurrection.',particle='heart',sound='block_amethyst_block_chime')})
]
for pid,name,colors,bold,role,icon,display,effects,skills in ROSTER:
    pet={'schema-version':2,'name':name,'description':role,'lore':[role+' companion.','XP advances Tiers; hiding displays does not pause progression.'],'gradient':colors,'style':{'bold':bold},'max-tier':60,'tier-xp-formula':'50 * %tier% ^ 1.6','tier-placeholders':[],
         'xp-gain-methods':[{'id':'melee_attack','multiplier':.3,'conditions':[]},{'id':'mob_kill','multiplier':2,'conditions':[]}],
         'effects':[{'id':key,'value':formula} for key,formula in effects.items()],'activate-conditions':[],'grant-permission':'','icon':icon,'entity-texture':'item:'+display,
         'trail':{'enabled':False,'particle':'cloud','gap':10,'amount':1,'y-offset':.2},'spawn-egg':{'enabled':True,'item':icon,'withdrawable':True,'withdraw-cost-tiers':0},'skills':skills,
         'tier-up-effects':[],'tier-up-messages':{1:[name+' grows into its role.']}}
    dump(P/f'{pid}.yml',pet)
dump(R/'aliases.yml',{'schema-version':2,'aliases':ALIASES})
config={'config-version':4,'text':{'small-caps':False,'gradient':{'enabled':True,'colors':['#4FD1C5','#8B5CF6']}},'disabled-in-worlds':[],
 'tiering':{'enabled':True,'require-permission':True,'permission':'abyssalpets.tiering.earn','default-player-enabled':True,'disabled-mode':'freeze'},
 'storage':{'autosave-seconds':30,'save-on-quit':True},'pet-slots':{'default':1,'max':5,'permission':'abyssalpets.slots.%s'},
 'pet-entity':{'enabled':True,'update-interval-ticks':5,'show-hologram':True,'name':'%pet% · Tier %tier%','x-offset':.75,'y-offset':.5,'z-offset':.75,'bobbing':True,'bobbing-intensity':.15,'rotation':True,'rotation-speed':10.,'scale':.6},
 'effect-refresh-ticks':40,'auto-deactivate-check-seconds':5,'skills':{'enabled':True,'min-chance':5.,'max-chance':15.,'default-cooldown-seconds':25,'announce':True},
 'pet-egg':{'redeem-conflict':'keep-higher','auto-activate-on-unlock':False},'tier-up':{'message':{'enabled':True,'lines':['Tier Up: %pet% reached Tier %tier%!']},'sound':{'enabled':True,'sound':'entity_player_levelup','volume':.8,'pitch':1.3}},
 'balance':{'units':'HP; 2 HP = 1 heart','passive-damage-cap':.30,'reduction-cap':.35,'dodge-cap':.15,'movement-cap':.25,'bonus-per-victim-hp':4.,'pvp-bonus-per-victim-hp':2.,'pvp-scaling':.5,'bonus-window-millis':1000},
 'protection':{'required':[],'fail-closed-when-detected':['WorldGuard','GriefPrevention','Towny','Lands','Residence'],'safe-zones':[]},
 'summons':{'owner-limit':2,'server-limit':64},'flight':{'deny-in-combat':True,'combat-seconds':10,'external-flight-permissions':['abyssalpets.external-flight'],'deny-if-cmi-without-adapter':True},
 'anti-farming':{'max-xp-per-award':1000.,'max-xp-per-second':1000.,'ignore-spawner-mobs':True,'ignore-placed-blocks':True},
 'gui':{'rows':6,'title':'Pets','pet-icon':{'name':'%pet% · Tier %tier%','max-tier-lore':['Max Tier']}},'tier-gui':{'rows':6,'title':'Tier Progression','tier-as-amount':False},'debug':False}
dump(R/'config.yml',config)
example=yaml.safe_load((P/'shadowfang.yml').read_text());example['name']='Example Companion';example['gradient']=['#4FD1C5','#8B5CF6'];dump(P/'_example.yml',example)
# Roster enumeration is machine-verified, not counted mentally.
actual=sorted(p.stem for p in P.glob('*.yml') if not p.name.startswith('_'))
expected=sorted(row[0] for row in ROSTER)
assert actual==expected,(actual,expected)
assert len(ALIASES)==20 and set(ALIASES.values())==set(expected)
(ROOT/'docs').mkdir(exist_ok=True)
(ROOT/'docs/default-roster.json').write_text(json.dumps({'pets':actual,'aliases':ALIASES},indent=2)+'\n')
print(json.dumps({'pet_count':len(actual),'pets':actual,'legacy_alias_count':len(ALIASES)},indent=2))
