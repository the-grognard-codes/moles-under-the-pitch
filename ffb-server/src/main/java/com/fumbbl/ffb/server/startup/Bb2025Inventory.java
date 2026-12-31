package com.fumbbl.ffb.server.startup;

import com.fumbbl.ffb.FactoryType.Factory;
import com.fumbbl.ffb.SeriousInjury;
import com.fumbbl.ffb.engine.NativeBindings.Contract;
import com.fumbbl.ffb.engine.NativeBindings.Entry;
import com.fumbbl.ffb.engine.NativeBindings.Key;
import com.fumbbl.ffb.engine.NativeBindings.Kind;
import com.fumbbl.ffb.factory.ArmorModifiers;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.factory.InjuryModifiers;
import com.fumbbl.ffb.inducement.CardType;
import com.fumbbl.ffb.inducement.Cards;
import com.fumbbl.ffb.inducement.InducementCollection;
import com.fumbbl.ffb.kickoff.KickoffResultMapping;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.model.skill.Skill;
import com.fumbbl.ffb.modifiers.CatchModifierCollection;
import com.fumbbl.ffb.modifiers.DodgeModifierCollection;
import com.fumbbl.ffb.modifiers.GazeModifierCollection;
import com.fumbbl.ffb.modifiers.GoForItModifierCollection;
import com.fumbbl.ffb.modifiers.InterceptionModifierCollection;
import com.fumbbl.ffb.modifiers.JumpModifierCollection;
import com.fumbbl.ffb.modifiers.JumpUpModifierCollection;
import com.fumbbl.ffb.modifiers.PassModifierCollection;
import com.fumbbl.ffb.modifiers.PickupModifierCollection;
import com.fumbbl.ffb.modifiers.RightStuffModifierCollection;
import com.fumbbl.ffb.report.IReport;
import com.fumbbl.ffb.report.ReportId;
import com.fumbbl.ffb.server.inducements.CardHandler;
import com.fumbbl.ffb.server.inducements.bb2025.prayers.PrayerHandler;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeServer;
import com.fumbbl.ffb.server.model.SkillBehaviour;
import com.fumbbl.ffb.server.model.change.ConditionalModelChangeObserver;
import com.fumbbl.ffb.server.step.DeferredCommand;
import com.fumbbl.ffb.server.step.DeferredCommandId;
import com.fumbbl.ffb.server.step.IStep;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.step.generator.SequenceGenerator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Explicit production inventory. Implementation names are compile-time references, never scan results. */
final class Bb2025Inventory {
    private final List<Entry> entries = new ArrayList<>();

    Bb2025Inventory() {
        seriousInjury();
        armorModifiers();
        factories();
        injuryModifiers();
        inducementCollection();
        kickoffResultMapping();
        mechanic();
        skill();
        catchModifierCollection();
        dodgeModifierCollection();
        goForItModifierCollection();
        interceptionModifierCollection();
        jumpModifierCollection();
        jumpUpModifierCollection();
        passModifierCollection();
        rightStuffModifierCollection();
        reports();
        prayerHandler();
        injuryTypeServer();
        skillBehaviour();
        conditionalModelChangeObserver();
        deferredCommand();
        steps();
        sequenceGenerator();
    }

    List<Entry> entries() {
        return List.copyOf(entries);
    }

    Contract contract() {
        // These families had no providers. Pickup uses its built-in collection.
        Set<Class<?>> empty = Set.of(Cards.class, CardType.class, GazeModifierCollection.class,
            PickupModifierCollection.class, CardHandler.class);
        return new Contract(requiredKeys(),
            Set.of(new Key(IStep.class, "handOver"), new Key(IStep.class, "dropFallingPlayers")), Set.of(), empty);
    }

    // Keep required domain keys independent of the implementations registered below.
    private Set<Key> requiredKeys() {
        Set<Key> keys = new HashSet<>();
        for (Factory id : Factory.values())
            if (id != Factory.LOGIC_PLUGIN) keys.add(new Key(INamedObjectFactory.class, id.name()));
        for (Mechanic.Type id : Mechanic.Type.values()) keys.add(new Key(Mechanic.class, id.name()));
        for (ReportId id : ReportId.values())
            if (id != ReportId.NONE) keys.add(new Key(IReport.class, id.getName()));
        for (StepId id : StepId.values())
            if (id != StepId.TEST) keys.add(new Key(IStep.class, id.getName()));
        for (DeferredCommandId id : DeferredCommandId.values()) keys.add(new Key(DeferredCommand.class, id.name()));
        var unused = Set.of(SequenceGenerator.Type.Card, SequenceGenerator.Type.KickTeamMate, SequenceGenerator.Type.SelectGazeTarget);
        for (SequenceGenerator.Type id : SequenceGenerator.Type.values())
            if (!unused.contains(id)) keys.add(new Key(SequenceGenerator.class, id.name()));
        keys.add(new Key(SeriousInjury.class, "enum"));
        keys.add(new Key(ArmorModifiers.class, "ArmorModifiers"));
        keys.add(new Key(InjuryModifiers.class, "InjuryModifiers"));
        keys.add(new Key(InducementCollection.class, "InducementCollection"));
        keys.add(new Key(KickoffResultMapping.class, "KickoffResultMapping"));
        require(keys, Skill.class,
            "\"Blastin' Solves Everything\"", "\"Excuse Me, Are You a Zoat?\"", "+AG", "+AV", "+MA", "+PA", "+ST",
            "A Sneaky Pair", "Accurate", "All You Can Eat", "Always Hungry", "Animal Savagery", "Animosity",
            "Arm Bar", "Baleful Hex", "Ball and Chain", "Beer Barrel Bash!", "Big Hand", "Black Ink", "Blast It!",
            "Blind Rage", "Block", "Bloodlust", "Bombardier", "Bone Head", "Bounding Leap", "Brawler",
            "Break Tackle", "Breathe Fire", "Bugman's XXXXXX", "Bullseye", "Cannoneer", "Catch",
            "Catch of the Day", "Chainsaw", "Claws", "Cloud Burster", "Crushing Blow", "Dauntless", "Decay",
            "Defensive", "Dirty Player", "Disturbing Presence", "Diving Catch", "Diving Tackle", "Dodge",
            "Drunkard", "Dump-Off", "Dwarfen Grit", "Dwarven Scourge", "Extra Arms", "Eye Gouge", "Fend",
            "Foul Appearance", "Frenzied Rush", "Frenzy", "Fumblerooski", "Furious Outburst",
            "Fury of the Blood God", "Give and Go", "Gored By The Bull", "Grab", "Guard", "Hail Mary Pass",
            "Halfling Luck", "Hatred", "Hit And Run", "Horns", "Hypnotic Gaze", "I'll Carry You", "I'll be back!",
            "Incorporeal", "Indomitable", "Insignificant", "Iron Hard Skin", "Juggernaut", "Jump Up", "Kaboom!",
            "Keen Player", "Kick", "Kick 'em while they're down!", "Kick Team-Mate", "Krump and Smash", "Leader",
            "Leap", "Lethal Flight", "Lone Fouler", "Loner", "Look Into My Eyes", "Lord of Chaos",
            "Master Assassin", "Maximum Carnage", "Mesmerising Dance", "Mighty Blow", "Monstrous Mouth",
            "Multiple Block", "My Ball", "Nerves of Steel", "No Ball", "Old Pro", "On The Ball", "Pass",
            "Pick-me-up", "Pile Driver", "Plague Ridden", "Pogo", "Prehensile Tail", "Primal Savagery", "Pro",
            "Projectile Vomit", "Pump Up The Crowd", "Punt", "Put the Boot In", "Putrid Regurgitation",
            "Quick Bite", "Quick Foul", "Raiding Party", "Ram", "Really Stupid", "Regeneration", "Reliable",
            "Right Stuff", "Saboteur", "Safe Pair Of Hands", "Safe Pass", "Savage Blow", "Savage Mauling",
            "Secret Weapon", "Shadowing", "Shot to Nothing", "Sidestep", "Slashing Nails", "Slayer",
            "Sneakiest of the Lot", "Sneaky Git", "Sprint", "Stab", "Stand Firm", "Star of the Show",
            "Steady Footing", "Strip Ball", "Strong Arm", "Strong Passing Game", "Stunty", "Sure Feet",
            "Sure Hands", "Swift As The Breeze", "Swoop", "Tackle", "Take Root", "Tasty Morsel", "Taunt",
            "Team Captain", "Tentacles", "The Ballista", "The Flashing Blade", "Thick Skull",
            "Thinking Man's Troll", "Throw Team-Mate", "Timmm-ber!", "Titchy", "Toxin Connoisseur", "Treacherous",
            "Trickster", "Two Heads", "Unchannelled Fury", "Unsteady", "Unstoppable Momentum", "Very Long Legs",
            "Vicious Vines", "Violent Innovator", "Watch Out!", "Whirling Dervish", "Wisdom of the White Dwarf",
            "Woodland Fury", "Working in Tandem", "Wrestle", "Yoink!");
        keys.add(new Key(CatchModifierCollection.class, "CatchModifierCollection"));
        keys.add(new Key(DodgeModifierCollection.class, "DodgeModifierCollection"));
        keys.add(new Key(GoForItModifierCollection.class, "GoForItModifierCollection"));
        keys.add(new Key(InterceptionModifierCollection.class, "InterceptionModifierCollection"));
        keys.add(new Key(JumpModifierCollection.class, "JumpModifierCollection"));
        keys.add(new Key(JumpUpModifierCollection.class, "JumpUpModifierCollection"));
        keys.add(new Key(PassModifierCollection.class, "PassModifierCollection"));
        keys.add(new Key(RightStuffModifierCollection.class, "RightStuffModifierCollection"));
        require(keys, PrayerHandler.class,
            "BadHabitsHandler", "BlessedStatueOfNuffleHandler", "DazzlingCatchingHandler", "FanInteractionHandler",
            "FoulingFrenzyHandler", "FriendsWithTheRefHandler", "GreasyCleatsHandler", "IntensiveTrainingHandler",
            "IronManHandler", "KnuckleDustersHandler", "MolesUnderThePitchHandler", "PerfectPassingHandler",
            "StilettoHandler", "ThrowARockHandler", "TreacherousTrapdoorHandler", "UnderScrutinyHandler");
        require(keys, InjuryTypeServer.class,
            "BallAndChain", "Bitten", "Block", "BlockProne", "BlockProneForSpp", "BlockStunned",
            "BlockStunnedForSpp", "Bomb", "BombForSpp", "BreatheFire", "BreatheFireForSpp", "Chainsaw",
            "ChainsawForSpp", "CrowdPush", "CrowdPushForSpp", "DropDodge", "DropDodgeForSpp", "DropGFI",
            "DropJump", "EatPlayer", "Fireball", "KTMCrowd", "KTMFumbleApoKoInjury", "KTMFumbleInjury", "KegHit",
            "Lightning", "PilingOnArmour", "PilingOnInjury", "ProjectileVomit", "QuickBite", "Sabotaged",
            "Saboteur", "TTMHitPlayer", "TTMHitPlayerForSpp", "TTMLanding", "ThenIStartedBlastin", "ThrowARock",
            "TrapDoorFall", "TrapDoorFallForSpp");
        require(keys, SkillBehaviour.class,
            "AgilityIncrease", "AnimalSavagery", "Animosity", "ArmourIncrease", "BlindRage", "Bloodlust",
            "Bombardier", "BoneHead", "Bullseye", "Catch", "CrushingBlow", "Dauntless", "DivingTackle", "Dodge",
            "DumpOff", "DwarfenGrit", "DwarvenScourge", "EyeGouge", "FoulAppearance", "Grab", "Horns",
            "Indomitable", "Juggernaut", "JumpUp", "KrumpAndSmash", "LoneFouler", "MasterAssassin",
            "MonstrousMouth", "MovementIncrease", "OldPro", "Pass", "PassingIncrease", "Ram", "ReallyStupid",
            "Saboteur", "SavageMauling", "Shadowing", "Sidestep", "Slayer", "SneakyGit", "Stab", "StandFirm",
            "StrengthIncrease", "Swoop", "TakeRoot", "Tentacles", "TheBallista", "ThrowTeamMate",
            "ToxinConnoisseur", "UnchannelledFury", "WatchOut", "Wrestle");
        require(keys, ConditionalModelChangeObserver.class,
            "CarriedPlayerCoordinateObserver", "ChompRemovalObserver");
        return keys;
    }

    private void require(Set<Key> keys, Class<?> family, String... names) {
        for (String name : names) keys.add(new Key(family, name));
    }

    private <T> void bind(Class<T> family, String name, Class<? extends T> implementation) {
        entries.add(new Entry(new Key(family, name), implementation, Kind.REQUIRED));
    }

    private void seriousInjury() {
        bind(SeriousInjury.class, "enum", com.fumbbl.ffb.bb2025.SeriousInjury.class);
    }

    private void armorModifiers() {
        bind(ArmorModifiers.class, "ArmorModifiers", com.fumbbl.ffb.factory.bb2025.ArmorModifiers.class);
    }

    private void factories() {
        bind(INamedObjectFactory.class, "ANIMATION_TYPE", com.fumbbl.ffb.factory.AnimationTypeFactory.class);
        bind(INamedObjectFactory.class, "APOTHECARY_MODE", com.fumbbl.ffb.factory.ApothecaryModeFactory.class);
        bind(INamedObjectFactory.class, "APOTHECARY_STATUS", com.fumbbl.ffb.factory.ApothecaryStatusFactory.class);
        bind(INamedObjectFactory.class, "ARMOUR_MODIFIER", com.fumbbl.ffb.factory.ArmorModifierFactory.class);
        bind(INamedObjectFactory.class, "BLOCK_RESULT", com.fumbbl.ffb.factory.BlockResultFactory.class);
        bind(INamedObjectFactory.class, "CARD", com.fumbbl.ffb.factory.CardFactory.class);
        bind(INamedObjectFactory.class, "CARD_EFFECT", com.fumbbl.ffb.factory.CardEffectFactory.class);
        bind(INamedObjectFactory.class, "CARD_HANDLER", com.fumbbl.ffb.server.factory.CardHandlerFactory.class);
        bind(INamedObjectFactory.class, "CARD_TYPE", com.fumbbl.ffb.factory.CardTypeFactory.class);
        bind(INamedObjectFactory.class, "CASUALTY_MODIFIER", com.fumbbl.ffb.factory.bb2025.CasualtyModifierFactory.class);
        bind(INamedObjectFactory.class, "CATCH_MODIFIER", com.fumbbl.ffb.factory.CatchModifierFactory.class);
        bind(INamedObjectFactory.class, "CATCH_SCATTER_THROWIN_MODE", com.fumbbl.ffb.factory.CatchScatterThrowInModeFactory.class);
        bind(INamedObjectFactory.class, "CONCEDE_GAME_STATUS", com.fumbbl.ffb.factory.ConcedeGameStatusFactory.class);
        bind(INamedObjectFactory.class, "DEFERRED_COMMAND", com.fumbbl.ffb.server.factory.bb2025.DeferredCommandFactory.class);
        bind(INamedObjectFactory.class, "DEFERRED_COMMAND_ID", com.fumbbl.ffb.server.factory.bb2025.DeferredCommandIdFactory.class);
        bind(INamedObjectFactory.class, "DIALOG_ID", com.fumbbl.ffb.factory.DialogIdFactory.class);
        bind(INamedObjectFactory.class, "DIRECTION", com.fumbbl.ffb.factory.DirectionFactory.class);
        bind(INamedObjectFactory.class, "DODGE_MODIFIER", com.fumbbl.ffb.factory.DodgeModifierFactory.class);
        bind(INamedObjectFactory.class, "GAME_OPTION_ID", com.fumbbl.ffb.factory.GameOptionIdFactory.class);
        bind(INamedObjectFactory.class, "GAME_STATUS", com.fumbbl.ffb.factory.GameStatusFactory.class);
        bind(INamedObjectFactory.class, "GAZE_MODIFIER", com.fumbbl.ffb.factory.GazeModifierFactory.class);
        bind(INamedObjectFactory.class, "GO_FOR_IT_MODIFIER", com.fumbbl.ffb.factory.common.GoForItModifierFactory.class);
        bind(INamedObjectFactory.class, "INDUCEMENT_PHASE", com.fumbbl.ffb.factory.InducementPhaseFactory.class);
        bind(INamedObjectFactory.class, "INDUCEMENT_TYPE", com.fumbbl.ffb.factory.InducementTypeFactory.class);
        bind(INamedObjectFactory.class, "INJURY_MODIFIER", com.fumbbl.ffb.factory.InjuryModifierFactory.class);
        bind(INamedObjectFactory.class, "INJURY_TYPE", com.fumbbl.ffb.factory.InjuryTypeFactory.class);
        bind(INamedObjectFactory.class, "INJURY_TYPE_SERVER", com.fumbbl.ffb.server.factory.InjuryTypeServerFactory.class);
        bind(INamedObjectFactory.class, "INTERCEPTION_MODIFIER", com.fumbbl.ffb.factory.InterceptionModifierFactory.class);
        bind(INamedObjectFactory.class, "JUMP_MODIFIER", com.fumbbl.ffb.factory.bb2025.JumpModifierFactory.class);
        bind(INamedObjectFactory.class, "JUMP_UP_MODIFIER", com.fumbbl.ffb.factory.JumpUpModifierFactory.class);
        bind(INamedObjectFactory.class, "KICKOFF_RESULT", com.fumbbl.ffb.factory.KickoffResultFactory.class);
        bind(INamedObjectFactory.class, "LEADER_STATE", com.fumbbl.ffb.factory.LeaderStateFactory.class);
        bind(INamedObjectFactory.class, "MECHANIC", com.fumbbl.ffb.factory.MechanicsFactory.class);
        bind(INamedObjectFactory.class, "MODEL_CHANGE_DATA_TYPE", com.fumbbl.ffb.factory.ModelChangeDataTypeFactory.class);
        bind(INamedObjectFactory.class, "MODEL_CHANGE_ID", com.fumbbl.ffb.factory.ModelChangeIdFactory.class);
        bind(INamedObjectFactory.class, "NET_COMMAND_ID", com.fumbbl.ffb.factory.application.NetCommandIdFactory.class);
        bind(INamedObjectFactory.class, "OBSERVERS", com.fumbbl.ffb.server.factory.ObserverFactory.class);
        bind(INamedObjectFactory.class, "PASSING_DISTANCE", com.fumbbl.ffb.factory.PassingDistanceFactory.class);
        bind(INamedObjectFactory.class, "PASS_MODIFIER", com.fumbbl.ffb.factory.PassModifierFactory.class);
        bind(INamedObjectFactory.class, "PASS_RESULT", com.fumbbl.ffb.factory.PassResultFactory.class);
        bind(INamedObjectFactory.class, "PICKUP_MODIFIER", com.fumbbl.ffb.factory.PickupModifierFactory.class);
        bind(INamedObjectFactory.class, "PLAYER_ACTION", com.fumbbl.ffb.factory.PlayerActionFactory.class);
        bind(INamedObjectFactory.class, "PLAYER_CHOICE_MODE", com.fumbbl.ffb.factory.PlayerChoiceModeFactory.class);
        bind(INamedObjectFactory.class, "PLAYER_GENDER", com.fumbbl.ffb.factory.PlayerGenderFactory.class);
        bind(INamedObjectFactory.class, "PLAYER_TYPE", com.fumbbl.ffb.factory.PlayerTypeFactory.class);
        bind(INamedObjectFactory.class, "PRAYER", com.fumbbl.ffb.factory.bb2025.PrayerFactory.class);
        bind(INamedObjectFactory.class, "PRAYER_HANDLER", com.fumbbl.ffb.server.factory.bb2025.PrayerHandlerFactory.class);
        bind(INamedObjectFactory.class, "PUSHBACK_MODE", com.fumbbl.ffb.factory.PushbackModeFactory.class);
        bind(INamedObjectFactory.class, "REPORT", com.fumbbl.ffb.factory.ReportFactory.class);
        bind(INamedObjectFactory.class, "REPORT_ID", com.fumbbl.ffb.factory.ReportIdFactory.class);
        bind(INamedObjectFactory.class, "RE_ROLLED_ACTION", com.fumbbl.ffb.factory.ReRolledActionFactory.class);
        bind(INamedObjectFactory.class, "RE_ROLL_PROPERTY", com.fumbbl.ffb.factory.ReRollPropertyFactory.class);
        bind(INamedObjectFactory.class, "RE_ROLL_SOURCE", com.fumbbl.ffb.factory.ReRollSourceFactory.class);
        bind(INamedObjectFactory.class, "RIGHT_STUFF_MODIFIER", com.fumbbl.ffb.factory.RightStuffModifierFactory.class);
        bind(INamedObjectFactory.class, "SEND_TO_BOX_REASON", com.fumbbl.ffb.factory.SendToBoxReasonFactory.class);
        bind(INamedObjectFactory.class, "SEQUENCE_GENERATOR", com.fumbbl.ffb.server.factory.SequenceGeneratorFactory.class);
        bind(INamedObjectFactory.class, "SERIOUS_INJURY", com.fumbbl.ffb.factory.SeriousInjuryFactory.class);
        bind(INamedObjectFactory.class, "SKILL", com.fumbbl.ffb.factory.SkillFactory.class);
        bind(INamedObjectFactory.class, "SKILL_CATEGORY", com.fumbbl.ffb.factory.SkillCategoryFactory.class);
        bind(INamedObjectFactory.class, "SKILL_PROPERTIES", com.fumbbl.ffb.factory.SkillPropertiesFactory.class);
        bind(INamedObjectFactory.class, "SKILL_USE", com.fumbbl.ffb.factory.SkillUseFactory.class);
        bind(INamedObjectFactory.class, "SOUND_ID", com.fumbbl.ffb.factory.SoundIdFactory.class);
        bind(INamedObjectFactory.class, "SPECIAL_EFFECT", com.fumbbl.ffb.factory.SpecialEffectFactory.class);
        bind(INamedObjectFactory.class, "STEP_ACTION", com.fumbbl.ffb.server.factory.StepActionFactory.class);
        bind(INamedObjectFactory.class, "STEP_ID", com.fumbbl.ffb.server.factory.StepIdFactory.class);
        bind(INamedObjectFactory.class, "TEAM_STATUS", com.fumbbl.ffb.factory.TeamStatusFactory.class);
        bind(INamedObjectFactory.class, "TEMPORARY_STAT_MODIFIER", com.fumbbl.ffb.factory.TemporaryStatModifierFactory.class);
        bind(INamedObjectFactory.class, "TURN_MODE", com.fumbbl.ffb.factory.TurnModeFactory.class);
        bind(INamedObjectFactory.class, "WEATHER", com.fumbbl.ffb.factory.WeatherFactory.class);
    }

    private void injuryModifiers() {
        bind(InjuryModifiers.class, "InjuryModifiers", com.fumbbl.ffb.factory.bb2025.InjuryModifiers.class);
    }

    private void inducementCollection() {
        bind(InducementCollection.class, "InducementCollection", com.fumbbl.ffb.inducement.bb2025.InducementCollection.class);
    }

    private void kickoffResultMapping() {
        bind(KickoffResultMapping.class, "KickoffResultMapping", com.fumbbl.ffb.kickoff.bb2025.KickoffResultMapping.class);
    }

    private void mechanic() {
        bind(Mechanic.class, "AGILITY", com.fumbbl.ffb.mechanics.bb2025.AgilityMechanic.class);
        bind(Mechanic.class, "APOTHECARY", com.fumbbl.ffb.mechanics.bb2025.ApothecaryMechanic.class);
        bind(Mechanic.class, "GAME", com.fumbbl.ffb.mechanics.bb2025.GameMechanic.class);
        bind(Mechanic.class, "INJURY", com.fumbbl.ffb.mechanics.bb2025.InjuryMechanic.class);
        bind(Mechanic.class, "JUMP", com.fumbbl.ffb.mechanics.bb2025.JumpMechanic.class);
        bind(Mechanic.class, "ON_THE_BALL", com.fumbbl.ffb.mechanics.bb2025.OnTheBallMechanic.class);
        bind(Mechanic.class, "PASS", com.fumbbl.ffb.mechanics.bb2025.PassMechanic.class);
        bind(Mechanic.class, "ROLL", com.fumbbl.ffb.server.mechanic.bb2025.RollMechanic.class);
        bind(Mechanic.class, "SETUP", com.fumbbl.ffb.server.mechanic.bb2025.SetupMechanic.class);
        bind(Mechanic.class, "SKILL", com.fumbbl.ffb.mechanics.bb2025.SkillMechanic.class);
        bind(Mechanic.class, "SPP", com.fumbbl.ffb.mechanics.bb2025.SppMechanic.class);
        bind(Mechanic.class, "STAT", com.fumbbl.ffb.mechanics.bb2025.StatsMechanic.class);
        bind(Mechanic.class, "STATE", com.fumbbl.ffb.server.mechanic.bb2025.StateMechanic.class);
        bind(Mechanic.class, "THROW_IN", com.fumbbl.ffb.mechanics.bb2025.ThrowInMechanic.class);
        bind(Mechanic.class, "TTM", com.fumbbl.ffb.mechanics.bb2025.TtmMechanic.class);
    }

    private void skill() {
        bind(Skill.class, "\"Blastin' Solves Everything\"", com.fumbbl.ffb.skill.bb2025.special.BlastinSolvesEverything.class);
        bind(Skill.class, "\"Excuse Me, Are You a Zoat?\"", com.fumbbl.ffb.skill.bb2025.special.ExcuseMeAreYouAZoat.class);
        bind(Skill.class, "+AG", com.fumbbl.ffb.skill.bb2025.AgilityIncrease.class);
        bind(Skill.class, "+AV", com.fumbbl.ffb.skill.bb2025.ArmourIncrease.class);
        bind(Skill.class, "+MA", com.fumbbl.ffb.skill.common.MovementIncrease.class);
        bind(Skill.class, "+PA", com.fumbbl.ffb.skill.bb2025.PassingIncrease.class);
        bind(Skill.class, "+ST", com.fumbbl.ffb.skill.bb2025.StrengthIncrease.class);
        bind(Skill.class, "A Sneaky Pair", com.fumbbl.ffb.skill.bb2025.special.ASneakyPair.class);
        bind(Skill.class, "Accurate", com.fumbbl.ffb.skill.bb2025.Accurate.class);
        bind(Skill.class, "All You Can Eat", com.fumbbl.ffb.skill.bb2025.special.AllYouCanEat.class);
        bind(Skill.class, "Always Hungry", com.fumbbl.ffb.skill.bb2025.AlwaysHungry.class);
        bind(Skill.class, "Animal Savagery", com.fumbbl.ffb.skill.bb2025.AnimalSavagery.class);
        bind(Skill.class, "Animosity", com.fumbbl.ffb.skill.bb2025.Animosity.class);
        bind(Skill.class, "Arm Bar", com.fumbbl.ffb.skill.bb2025.ArmBar.class);
        bind(Skill.class, "Baleful Hex", com.fumbbl.ffb.skill.bb2025.special.BalefulHex.class);
        bind(Skill.class, "Ball and Chain", com.fumbbl.ffb.skill.bb2025.BallAndChain.class);
        bind(Skill.class, "Beer Barrel Bash!", com.fumbbl.ffb.skill.bb2025.special.BeerBarrelBash.class);
        bind(Skill.class, "Big Hand", com.fumbbl.ffb.skill.bb2025.BigHand.class);
        bind(Skill.class, "Black Ink", com.fumbbl.ffb.skill.bb2025.special.BlackInk.class);
        bind(Skill.class, "Blast It!", com.fumbbl.ffb.skill.bb2025.special.BlastIt.class);
        bind(Skill.class, "Blind Rage", com.fumbbl.ffb.skill.bb2025.special.BlindRage.class);
        bind(Skill.class, "Block", com.fumbbl.ffb.skill.common.Block.class);
        bind(Skill.class, "Bloodlust", com.fumbbl.ffb.skill.bb2025.Bloodlust.class);
        bind(Skill.class, "Bombardier", com.fumbbl.ffb.skill.bb2025.Bombardier.class);
        bind(Skill.class, "Bone Head", com.fumbbl.ffb.skill.bb2025.BoneHead.class);
        bind(Skill.class, "Bounding Leap", com.fumbbl.ffb.skill.bb2025.special.BoundingLeap.class);
        bind(Skill.class, "Brawler", com.fumbbl.ffb.skill.bb2025.Brawler.class);
        bind(Skill.class, "Break Tackle", com.fumbbl.ffb.skill.bb2025.BreakTackle.class);
        bind(Skill.class, "Breathe Fire", com.fumbbl.ffb.skill.bb2025.BreatheFire.class);
        bind(Skill.class, "Bugman's XXXXXX", com.fumbbl.ffb.skill.bb2025.special.BugmansXXXXXX.class);
        bind(Skill.class, "Bullseye", com.fumbbl.ffb.skill.bb2025.Bullseye.class);
        bind(Skill.class, "Cannoneer", com.fumbbl.ffb.skill.bb2025.Cannoneer.class);
        bind(Skill.class, "Catch", com.fumbbl.ffb.skill.common.Catch.class);
        bind(Skill.class, "Catch of the Day", com.fumbbl.ffb.skill.bb2025.special.CatchOfTheDay.class);
        bind(Skill.class, "Chainsaw", com.fumbbl.ffb.skill.bb2025.Chainsaw.class);
        bind(Skill.class, "Claws", com.fumbbl.ffb.skill.bb2025.Claws.class);
        bind(Skill.class, "Cloud Burster", com.fumbbl.ffb.skill.bb2025.CloudBurster.class);
        bind(Skill.class, "Crushing Blow", com.fumbbl.ffb.skill.bb2025.special.CrushingBlow.class);
        bind(Skill.class, "Dauntless", com.fumbbl.ffb.skill.common.Dauntless.class);
        bind(Skill.class, "Decay", com.fumbbl.ffb.skill.bb2025.Decay.class);
        bind(Skill.class, "Defensive", com.fumbbl.ffb.skill.bb2025.Defensive.class);
        bind(Skill.class, "Dirty Player", com.fumbbl.ffb.skill.bb2025.DirtyPlayer.class);
        bind(Skill.class, "Disturbing Presence", com.fumbbl.ffb.skill.common.DisturbingPresence.class);
        bind(Skill.class, "Diving Catch", com.fumbbl.ffb.skill.common.DivingCatch.class);
        bind(Skill.class, "Diving Tackle", com.fumbbl.ffb.skill.bb2025.DivingTackle.class);
        bind(Skill.class, "Dodge", com.fumbbl.ffb.skill.bb2025.Dodge.class);
        bind(Skill.class, "Drunkard", com.fumbbl.ffb.skill.bb2025.Drunkard.class);
        bind(Skill.class, "Dump-Off", com.fumbbl.ffb.skill.common.DumpOff.class);
        bind(Skill.class, "Dwarfen Grit", com.fumbbl.ffb.skill.bb2025.special.DwarfenGrit.class);
        bind(Skill.class, "Dwarven Scourge", com.fumbbl.ffb.skill.bb2025.special.DwarvenScourge.class);
        bind(Skill.class, "Extra Arms", com.fumbbl.ffb.skill.common.ExtraArms.class);
        bind(Skill.class, "Eye Gouge", com.fumbbl.ffb.skill.bb2025.EyeGouge.class);
        bind(Skill.class, "Fend", com.fumbbl.ffb.skill.common.Fend.class);
        bind(Skill.class, "Foul Appearance", com.fumbbl.ffb.skill.common.FoulAppearance.class);
        bind(Skill.class, "Frenzied Rush", com.fumbbl.ffb.skill.bb2025.special.FrenziedRush.class);
        bind(Skill.class, "Frenzy", com.fumbbl.ffb.skill.bb2025.Frenzy.class);
        bind(Skill.class, "Fumblerooski", com.fumbbl.ffb.skill.bb2025.Fumblerooski.class);
        bind(Skill.class, "Furious Outburst", com.fumbbl.ffb.skill.bb2025.special.FuriousOutburst.class);
        bind(Skill.class, "Fury of the Blood God", com.fumbbl.ffb.skill.bb2025.special.FuryOfTheBloodGod.class);
        bind(Skill.class, "Give and Go", com.fumbbl.ffb.skill.bb2025.GiveAndGo.class);
        bind(Skill.class, "Gored By The Bull", com.fumbbl.ffb.skill.bb2025.special.GoredByTheBull.class);
        bind(Skill.class, "Grab", com.fumbbl.ffb.skill.bb2025.Grab.class);
        bind(Skill.class, "Guard", com.fumbbl.ffb.skill.bb2025.Guard.class);
        bind(Skill.class, "Hail Mary Pass", com.fumbbl.ffb.skill.common.HailMaryPass.class);
        bind(Skill.class, "Halfling Luck", com.fumbbl.ffb.skill.bb2025.special.HalflingLuck.class);
        bind(Skill.class, "Hatred", com.fumbbl.ffb.skill.bb2025.Hatred.class);
        bind(Skill.class, "Hit And Run", com.fumbbl.ffb.skill.bb2025.HitAndRun.class);
        bind(Skill.class, "Horns", com.fumbbl.ffb.skill.common.Horns.class);
        bind(Skill.class, "Hypnotic Gaze", com.fumbbl.ffb.skill.bb2025.HypnoticGaze.class);
        bind(Skill.class, "I'll Carry You", com.fumbbl.ffb.skill.bb2025.special.IllCarryYou.class);
        bind(Skill.class, "I'll be back!", com.fumbbl.ffb.skill.bb2025.special.IllBeBack.class);
        bind(Skill.class, "Incorporeal", com.fumbbl.ffb.skill.bb2025.special.Incorporeal.class);
        bind(Skill.class, "Indomitable", com.fumbbl.ffb.skill.bb2025.special.Indomitable.class);
        bind(Skill.class, "Insignificant", com.fumbbl.ffb.skill.bb2025.Insignificant.class);
        bind(Skill.class, "Iron Hard Skin", com.fumbbl.ffb.skill.bb2025.IronHardSkin.class);
        bind(Skill.class, "Juggernaut", com.fumbbl.ffb.skill.bb2025.Juggernaut.class);
        bind(Skill.class, "Jump Up", com.fumbbl.ffb.skill.common.JumpUp.class);
        bind(Skill.class, "Kaboom!", com.fumbbl.ffb.skill.bb2025.special.Kaboom.class);
        bind(Skill.class, "Keen Player", com.fumbbl.ffb.skill.bb2025.special.KeenPlayer.class);
        bind(Skill.class, "Kick", com.fumbbl.ffb.skill.bb2025.Kick.class);
        bind(Skill.class, "Kick 'em while they're down!", com.fumbbl.ffb.skill.bb2025.special.KickEmWhileTheyReDown.class);
        bind(Skill.class, "Kick Team-Mate", com.fumbbl.ffb.skill.bb2025.KickTeamMate.class);
        bind(Skill.class, "Krump and Smash", com.fumbbl.ffb.skill.bb2025.special.KrumpAndSmash.class);
        bind(Skill.class, "Leader", com.fumbbl.ffb.skill.bb2025.Leader.class);
        bind(Skill.class, "Leap", com.fumbbl.ffb.skill.bb2025.Leap.class);
        bind(Skill.class, "Lethal Flight", com.fumbbl.ffb.skill.bb2025.LethalFlight.class);
        bind(Skill.class, "Lone Fouler", com.fumbbl.ffb.skill.bb2025.LoneFouler.class);
        bind(Skill.class, "Loner", com.fumbbl.ffb.skill.bb2025.Loner.class);
        bind(Skill.class, "Look Into My Eyes", com.fumbbl.ffb.skill.bb2025.special.LookIntoMyEyes.class);
        bind(Skill.class, "Lord of Chaos", com.fumbbl.ffb.skill.bb2025.special.LordOfChaos.class);
        bind(Skill.class, "Master Assassin", com.fumbbl.ffb.skill.bb2025.special.MasterAssassin.class);
        bind(Skill.class, "Maximum Carnage", com.fumbbl.ffb.skill.bb2025.special.MaximumCarnage.class);
        bind(Skill.class, "Mesmerising Dance", com.fumbbl.ffb.skill.bb2025.special.MesmerisingDance.class);
        bind(Skill.class, "Mighty Blow", com.fumbbl.ffb.skill.bb2025.MightyBlow.class);
        bind(Skill.class, "Monstrous Mouth", com.fumbbl.ffb.skill.bb2025.MonstrousMouth.class);
        bind(Skill.class, "Multiple Block", com.fumbbl.ffb.skill.bb2025.MultipleBlock.class);
        bind(Skill.class, "My Ball", com.fumbbl.ffb.skill.bb2025.MyBall.class);
        bind(Skill.class, "Nerves of Steel", com.fumbbl.ffb.skill.bb2025.NervesOfSteel.class);
        bind(Skill.class, "No Ball", com.fumbbl.ffb.skill.bb2025.NoBall.class);
        bind(Skill.class, "Old Pro", com.fumbbl.ffb.skill.bb2025.special.OldPro.class);
        bind(Skill.class, "On The Ball", com.fumbbl.ffb.skill.bb2025.OnTheBall.class);
        bind(Skill.class, "Pass", com.fumbbl.ffb.skill.common.Pass.class);
        bind(Skill.class, "Pick-me-up", com.fumbbl.ffb.skill.bb2025.PickMeUp.class);
        bind(Skill.class, "Pile Driver", com.fumbbl.ffb.skill.bb2025.PileDriver.class);
        bind(Skill.class, "Plague Ridden", com.fumbbl.ffb.skill.bb2025.PlagueRidden.class);
        bind(Skill.class, "Pogo", com.fumbbl.ffb.skill.bb2025.Pogo.class);
        bind(Skill.class, "Prehensile Tail", com.fumbbl.ffb.skill.bb2025.PrehensileTail.class);
        bind(Skill.class, "Primal Savagery", com.fumbbl.ffb.skill.bb2025.special.PrimalSavagery.class);
        bind(Skill.class, "Pro", com.fumbbl.ffb.skill.bb2025.Pro.class);
        bind(Skill.class, "Projectile Vomit", com.fumbbl.ffb.skill.bb2025.ProjectileVomit.class);
        bind(Skill.class, "Pump Up The Crowd", com.fumbbl.ffb.skill.bb2025.special.PumpUpTheCrowd.class);
        bind(Skill.class, "Punt", com.fumbbl.ffb.skill.bb2025.Punt.class);
        bind(Skill.class, "Put the Boot In", com.fumbbl.ffb.skill.bb2025.PutTheBootIn.class);
        bind(Skill.class, "Putrid Regurgitation", com.fumbbl.ffb.skill.bb2025.special.PutridRegurgitation.class);
        bind(Skill.class, "Quick Bite", com.fumbbl.ffb.skill.bb2025.special.QuickBite.class);
        bind(Skill.class, "Quick Foul", com.fumbbl.ffb.skill.bb2025.QuickFoul.class);
        bind(Skill.class, "Raiding Party", com.fumbbl.ffb.skill.bb2025.special.RaidingParty.class);
        bind(Skill.class, "Ram", com.fumbbl.ffb.skill.bb2025.special.Ram.class);
        bind(Skill.class, "Really Stupid", com.fumbbl.ffb.skill.bb2025.ReallyStupid.class);
        bind(Skill.class, "Regeneration", com.fumbbl.ffb.skill.bb2025.Regeneration.class);
        bind(Skill.class, "Reliable", com.fumbbl.ffb.skill.bb2025.special.Reliable.class);
        bind(Skill.class, "Right Stuff", com.fumbbl.ffb.skill.bb2025.RightStuff.class);
        bind(Skill.class, "Saboteur", com.fumbbl.ffb.skill.bb2025.Saboteur.class);
        bind(Skill.class, "Safe Pair Of Hands", com.fumbbl.ffb.skill.bb2025.SafePairOfHands.class);
        bind(Skill.class, "Safe Pass", com.fumbbl.ffb.skill.bb2025.SafePass.class);
        bind(Skill.class, "Savage Blow", com.fumbbl.ffb.skill.bb2025.special.SavageBlow.class);
        bind(Skill.class, "Savage Mauling", com.fumbbl.ffb.skill.bb2025.special.SavageMauling.class);
        bind(Skill.class, "Secret Weapon", com.fumbbl.ffb.skill.bb2025.SecretWeapon.class);
        bind(Skill.class, "Shadowing", com.fumbbl.ffb.skill.bb2025.Shadowing.class);
        bind(Skill.class, "Shot to Nothing", com.fumbbl.ffb.skill.bb2025.special.ShotToNothing.class);
        bind(Skill.class, "Sidestep", com.fumbbl.ffb.skill.bb2025.Sidestep.class);
        bind(Skill.class, "Slashing Nails", com.fumbbl.ffb.skill.bb2025.special.SlashingNails.class);
        bind(Skill.class, "Slayer", com.fumbbl.ffb.skill.bb2025.special.Slayer.class);
        bind(Skill.class, "Sneakiest of the Lot", com.fumbbl.ffb.skill.bb2025.special.SneakiestOfTheLot.class);
        bind(Skill.class, "Sneaky Git", com.fumbbl.ffb.skill.bb2025.SneakyGit.class);
        bind(Skill.class, "Sprint", com.fumbbl.ffb.skill.common.Sprint.class);
        bind(Skill.class, "Stab", com.fumbbl.ffb.skill.bb2025.Stab.class);
        bind(Skill.class, "Stand Firm", com.fumbbl.ffb.skill.common.StandFirm.class);
        bind(Skill.class, "Star of the Show", com.fumbbl.ffb.skill.bb2025.special.StarOfTheShow.class);
        bind(Skill.class, "Steady Footing", com.fumbbl.ffb.skill.bb2025.SteadyFooting.class);
        bind(Skill.class, "Strip Ball", com.fumbbl.ffb.skill.common.StripBall.class);
        bind(Skill.class, "Strong Arm", com.fumbbl.ffb.skill.bb2025.StrongArm.class);
        bind(Skill.class, "Strong Passing Game", com.fumbbl.ffb.skill.bb2025.special.StrongPassingGame.class);
        bind(Skill.class, "Stunty", com.fumbbl.ffb.skill.bb2025.Stunty.class);
        bind(Skill.class, "Sure Feet", com.fumbbl.ffb.skill.bb2025.SureFeet.class);
        bind(Skill.class, "Sure Hands", com.fumbbl.ffb.skill.common.SureHands.class);
        bind(Skill.class, "Swift As The Breeze", com.fumbbl.ffb.skill.bb2025.special.SwiftAsTheBreeze.class);
        bind(Skill.class, "Swoop", com.fumbbl.ffb.skill.bb2025.Swoop.class);
        bind(Skill.class, "Tackle", com.fumbbl.ffb.skill.common.Tackle.class);
        bind(Skill.class, "Take Root", com.fumbbl.ffb.skill.bb2025.TakeRoot.class);
        bind(Skill.class, "Tasty Morsel", com.fumbbl.ffb.skill.bb2025.special.TastyMorsel.class);
        bind(Skill.class, "Taunt", com.fumbbl.ffb.skill.bb2025.Taunt.class);
        bind(Skill.class, "Team Captain", com.fumbbl.ffb.skill.bb2025.special.TeamCaptain.class);
        bind(Skill.class, "Tentacles", com.fumbbl.ffb.skill.common.Tentacles.class);
        bind(Skill.class, "The Ballista", com.fumbbl.ffb.skill.bb2025.special.TheBallista.class);
        bind(Skill.class, "The Flashing Blade", com.fumbbl.ffb.skill.bb2025.special.TheFlashingBlade.class);
        bind(Skill.class, "Thick Skull", com.fumbbl.ffb.skill.common.ThickSkull.class);
        bind(Skill.class, "Thinking Man's Troll", com.fumbbl.ffb.skill.bb2025.special.ThinkingMansTroll.class);
        bind(Skill.class, "Throw Team-Mate", com.fumbbl.ffb.skill.bb2025.ThrowTeamMate.class);
        bind(Skill.class, "Timmm-ber!", com.fumbbl.ffb.skill.bb2025.Timmmber.class);
        bind(Skill.class, "Titchy", com.fumbbl.ffb.skill.bb2025.Titchy.class);
        bind(Skill.class, "Toxin Connoisseur", com.fumbbl.ffb.skill.bb2025.special.ToxinConnoisseur.class);
        bind(Skill.class, "Treacherous", com.fumbbl.ffb.skill.bb2025.special.Treacherous.class);
        bind(Skill.class, "Trickster", com.fumbbl.ffb.skill.bb2025.Trickster.class);
        bind(Skill.class, "Two Heads", com.fumbbl.ffb.skill.common.TwoHeads.class);
        bind(Skill.class, "Unchannelled Fury", com.fumbbl.ffb.skill.bb2025.UnchannelledFury.class);
        bind(Skill.class, "Unsteady", com.fumbbl.ffb.skill.bb2025.Unsteady.class);
        bind(Skill.class, "Unstoppable Momentum", com.fumbbl.ffb.skill.bb2025.special.UnstoppableMomentum.class);
        bind(Skill.class, "Very Long Legs", com.fumbbl.ffb.skill.bb2025.VeryLongLegs.class);
        bind(Skill.class, "Vicious Vines", com.fumbbl.ffb.skill.bb2025.special.ViciousVines.class);
        bind(Skill.class, "Violent Innovator", com.fumbbl.ffb.skill.bb2025.ViolentInnovator.class);
        bind(Skill.class, "Watch Out!", com.fumbbl.ffb.skill.bb2025.special.WatchOut.class);
        bind(Skill.class, "Whirling Dervish", com.fumbbl.ffb.skill.bb2025.special.WhirlingDervish.class);
        bind(Skill.class, "Wisdom of the White Dwarf", com.fumbbl.ffb.skill.bb2025.special.WisdomOfTheWhiteDwarf.class);
        bind(Skill.class, "Woodland Fury", com.fumbbl.ffb.skill.bb2025.special.WoodlandFury.class);
        bind(Skill.class, "Working in Tandem", com.fumbbl.ffb.skill.bb2025.special.WorkingInTandem.class);
        bind(Skill.class, "Wrestle", com.fumbbl.ffb.skill.common.Wrestle.class);
        bind(Skill.class, "Yoink!", com.fumbbl.ffb.skill.bb2025.special.Yoink.class);
    }

    private void catchModifierCollection() {
        bind(CatchModifierCollection.class, "CatchModifierCollection", com.fumbbl.ffb.modifiers.bb2025.CatchModifierCollection.class);
    }

    private void dodgeModifierCollection() {
        bind(DodgeModifierCollection.class, "DodgeModifierCollection", com.fumbbl.ffb.modifiers.bb2025.DodgeModifierCollection.class);
    }

    private void goForItModifierCollection() {
        bind(GoForItModifierCollection.class, "GoForItModifierCollection", com.fumbbl.ffb.modifiers.bb2025.GoForItModifierCollection.class);
    }

    private void interceptionModifierCollection() {
        bind(InterceptionModifierCollection.class, "InterceptionModifierCollection", com.fumbbl.ffb.modifiers.bb2025.InterceptionModifierCollection.class);
    }

    private void jumpModifierCollection() {
        bind(JumpModifierCollection.class, "JumpModifierCollection", com.fumbbl.ffb.modifiers.bb2025.JumpModifierCollection.class);
    }

    private void jumpUpModifierCollection() {
        bind(JumpUpModifierCollection.class, "JumpUpModifierCollection", com.fumbbl.ffb.modifiers.bb2025.JumpUpModifierCollection.class);
    }

    private void passModifierCollection() {
        bind(PassModifierCollection.class, "PassModifierCollection", com.fumbbl.ffb.modifiers.bb2025.PassModifierCollection.class);
    }

    private void rightStuffModifierCollection() {
        bind(RightStuffModifierCollection.class, "RightStuffModifierCollection", com.fumbbl.ffb.modifiers.bb2025.RightStuffModifierCollection.class);
    }

    private void reports() {
        bind(IReport.class, "allYouCanEat", com.fumbbl.ffb.report.bb2025.ReportAllYouCanEatRoll.class);
        bind(IReport.class, "alwaysHungryRoll", com.fumbbl.ffb.report.ReportAlwaysHungryRoll.class);
        bind(IReport.class, "animalSavagery", com.fumbbl.ffb.report.bb2025.ReportAnimalSavagery.class);
        bind(IReport.class, "animosityRoll", com.fumbbl.ffb.report.ReportAnimosityRoll.class);
        bind(IReport.class, "apothecaryChoice", com.fumbbl.ffb.report.ReportApothecaryChoice.class);
        bind(IReport.class, "apothecaryRoll", com.fumbbl.ffb.report.bb2025.ReportApothecaryRoll.class);
        bind(IReport.class, "argueTheCall", com.fumbbl.ffb.report.bb2025.ReportArgueTheCallRoll.class);
        bind(IReport.class, "balefulHex", com.fumbbl.ffb.report.bb2025.ReportBalefulHexRoll.class);
        bind(IReport.class, "biasedRef", com.fumbbl.ffb.report.bb2025.ReportBiasedRef.class);
        bind(IReport.class, "blitzRoll", com.fumbbl.ffb.report.bb2025.ReportBlitzRoll.class);
        bind(IReport.class, "block", com.fumbbl.ffb.report.ReportBlock.class);
        bind(IReport.class, "blockChoice", com.fumbbl.ffb.report.ReportBlockChoice.class);
        bind(IReport.class, "blockReRoll", com.fumbbl.ffb.report.bb2025.ReportBlockReRoll.class);
        bind(IReport.class, "blockRoll", com.fumbbl.ffb.report.ReportBlockRoll.class);
        bind(IReport.class, "bloodLustRoll", com.fumbbl.ffb.report.ReportBloodLustRoll.class);
        bind(IReport.class, "bombOutOfBounds", com.fumbbl.ffb.report.ReportBombOutOfBounds.class);
        bind(IReport.class, "breatheFire", com.fumbbl.ffb.report.bb2025.ReportBreatheFire.class);
        bind(IReport.class, "briberyAndCorruptionReRoll", com.fumbbl.ffb.report.bb2025.ReportBriberyAndCorruptionReRoll.class);
        bind(IReport.class, "bribesRoll", com.fumbbl.ffb.report.ReportBribesRoll.class);
        bind(IReport.class, "brilliantCoachingReRoll", com.fumbbl.ffb.report.bb2025.ReportBrilliantCoachingReRollsLost.class);
        bind(IReport.class, "cardDeactivated", com.fumbbl.ffb.report.ReportCardDeactivated.class);
        bind(IReport.class, "catchOfTheDay", com.fumbbl.ffb.report.bb2025.ReportCatchOfTheDayRoll.class);
        bind(IReport.class, "catchRoll", com.fumbbl.ffb.report.ReportCatchRoll.class);
        bind(IReport.class, "chainsawRoll", com.fumbbl.ffb.report.ReportChainsawRoll.class);
        bind(IReport.class, "cheeringFans", com.fumbbl.ffb.report.bb2025.ReportCheeringFans.class);
        bind(IReport.class, "chompRemoved", com.fumbbl.ffb.report.bb2025.ReportChompRemoved.class);
        bind(IReport.class, "chompRoll", com.fumbbl.ffb.report.bb2025.ReportChompRoll.class);
        bind(IReport.class, "cloudBurster", com.fumbbl.ffb.report.bb2025.ReportCloudBurster.class);
        bind(IReport.class, "coinThrow", com.fumbbl.ffb.report.ReportCoinThrow.class);
        bind(IReport.class, "confusionRoll", com.fumbbl.ffb.report.ReportConfusionRoll.class);
        bind(IReport.class, "dauntlessRoll", com.fumbbl.ffb.report.ReportDauntlessRoll.class);
        bind(IReport.class, "dedicatedFans", com.fumbbl.ffb.report.bb2025.ReportDedicatedFans.class);
        bind(IReport.class, "defectingPlayers", com.fumbbl.ffb.report.ReportDefectingPlayers.class);
        bind(IReport.class, "dodgeRoll", com.fumbbl.ffb.report.bb2025.ReportDodgeRoll.class);
        bind(IReport.class, "dodgySnackRoll", com.fumbbl.ffb.report.bb2025.ReportDodgySnackRoll.class);
        bind(IReport.class, "doubleHiredStaff", com.fumbbl.ffb.report.bb2025.ReportDoubleHiredStaff.class);
        bind(IReport.class, "doubleHiredStarPlayer", com.fumbbl.ffb.report.ReportDoubleHiredStarPlayer.class);
        bind(IReport.class, "dwarfenWisdomRoll", com.fumbbl.ffb.report.bb2025.ReportDwarfenWisdomRoll.class);
        bind(IReport.class, "escapeRoll", com.fumbbl.ffb.report.ReportEscapeRoll.class);
        bind(IReport.class, "event", com.fumbbl.ffb.report.bb2025.ReportEvent.class);
        bind(IReport.class, "extraReRoll", com.fumbbl.ffb.report.bb2025.ReportKickoffExtraReRoll.class);
        bind(IReport.class, "fanFactor", com.fumbbl.ffb.report.bb2025.ReportFanFactor.class);
        bind(IReport.class, "foul", com.fumbbl.ffb.report.ReportFoul.class);
        bind(IReport.class, "foulAppearanceRoll", com.fumbbl.ffb.report.ReportFoulAppearanceRoll.class);
        bind(IReport.class, "freePettyCash", com.fumbbl.ffb.report.bb2025.ReportFreePettyCash.class);
        bind(IReport.class, "fumbblResultUpload", com.fumbbl.ffb.report.ReportFumbblResultUpload.class);
        bind(IReport.class, "fumblerooskie", com.fumbbl.ffb.report.bb2025.ReportFumblerooskie.class);
        bind(IReport.class, "gettingEvenRoll", com.fumbbl.ffb.report.bb2025.ReportGettingEvenRoll.class);
        bind(IReport.class, "goForItRoll", com.fumbbl.ffb.report.ReportGoForItRoll.class);
        bind(IReport.class, "handOver", com.fumbbl.ffb.report.ReportHandOver.class);
        bind(IReport.class, "hitAndRun", com.fumbbl.ffb.report.bb2025.ReportHitAndRun.class);
        bind(IReport.class, "hypnoticGazeRoll", com.fumbbl.ffb.report.bb2025.ReportHypnoticGazeRoll.class);
        bind(IReport.class, "indomitable", com.fumbbl.ffb.report.bb2025.ReportIndomitable.class);
        bind(IReport.class, "inducement", com.fumbbl.ffb.report.ReportInducement.class);
        bind(IReport.class, "injury", com.fumbbl.ffb.report.bb2025.ReportInjury.class);
        bind(IReport.class, "interceptionRoll", com.fumbbl.ffb.report.ReportInterceptionRoll.class);
        bind(IReport.class, "jumpUpRoll", com.fumbbl.ffb.report.ReportJumpUpRoll.class);
        bind(IReport.class, "kickTeamMateFumble", com.fumbbl.ffb.report.bb2025.ReportKickTeamMateFumble.class);
        bind(IReport.class, "kickTeamMateRoll", com.fumbbl.ffb.report.bb2025.ReportKickTeamMateRoll.class);
        bind(IReport.class, "kickoffDodgySnack", com.fumbbl.ffb.report.bb2025.ReportKickoffDodgySnack.class);
        bind(IReport.class, "kickoffPitchInvasion", com.fumbbl.ffb.report.bb2025.ReportKickoffPitchInvasion.class);
        bind(IReport.class, "kickoffResult", com.fumbbl.ffb.report.ReportKickoffResult.class);
        bind(IReport.class, "kickoffScatter", com.fumbbl.ffb.report.ReportKickoffScatter.class);
        bind(IReport.class, "kickoffSequenceActivationsCount", com.fumbbl.ffb.report.bb2025.ReportKickoffSequenceActivationsCount.class);
        bind(IReport.class, "kickoffSequenceActivationsExhausted", com.fumbbl.ffb.report.bb2025.ReportKickoffSequenceActivationsExhausted.class);
        bind(IReport.class, "kickoffTimeout", com.fumbbl.ffb.report.bb2025.ReportKickoffTimeout.class);
        bind(IReport.class, "leader", com.fumbbl.ffb.report.ReportLeader.class);
        bind(IReport.class, "leapRoll", com.fumbbl.ffb.report.ReportJumpRoll.class);
        bind(IReport.class, "lookIntoMyEyesRoll", com.fumbbl.ffb.report.bb2025.ReportLookIntoMyEyesRoll.class);
        bind(IReport.class, "mascotUsed", com.fumbbl.ffb.report.bb2025.ReportMascotUsed.class);
        bind(IReport.class, "masterChefRoll", com.fumbbl.ffb.report.ReportMasterChefRoll.class);
        bind(IReport.class, "modifiedDodgeResultSuccessful", com.fumbbl.ffb.report.bb2025.ReportModifiedDodgeResultSuccessful.class);
        bind(IReport.class, "modifiedPassResult", com.fumbbl.ffb.report.bb2025.ReportModifiedPassResult.class);
        bind(IReport.class, "mostValuablePlayers", com.fumbbl.ffb.report.ReportMostValuablePlayers.class);
        bind(IReport.class, "nervesOfSteel", com.fumbbl.ffb.report.bb2025.ReportNervesOfSteel.class);
        bind(IReport.class, "oldPro", com.fumbbl.ffb.report.bb2025.ReportOldPro.class);
        bind(IReport.class, "passBlock", com.fumbbl.ffb.report.ReportPassBlock.class);
        bind(IReport.class, "passRoll", com.fumbbl.ffb.report.bb2025.ReportPassRoll.class);
        bind(IReport.class, "penaltyShootout", com.fumbbl.ffb.report.bb2025.ReportPenaltyShootout.class);
        bind(IReport.class, "pickMeUp", com.fumbbl.ffb.report.bb2025.ReportPickMeUp.class);
        bind(IReport.class, "pickUpRoll", com.fumbbl.ffb.report.bb2025.ReportPickupRoll.class);
        bind(IReport.class, "placedBallDirection", com.fumbbl.ffb.report.bb2025.ReportPlaceBallDirection.class);
        bind(IReport.class, "playCard", com.fumbbl.ffb.report.ReportPlayCard.class);
        bind(IReport.class, "playerAction", com.fumbbl.ffb.report.ReportPlayerAction.class);
        bind(IReport.class, "playerEvent", com.fumbbl.ffb.report.bb2025.ReportPlayerEvent.class);
        bind(IReport.class, "prayerAmount", com.fumbbl.ffb.report.bb2025.ReportPrayerAmount.class);
        bind(IReport.class, "prayerEnd", com.fumbbl.ffb.report.bb2025.ReportPrayerEnd.class);
        bind(IReport.class, "prayerRoll", com.fumbbl.ffb.report.bb2025.ReportPrayerRoll.class);
        bind(IReport.class, "prayerWasted", com.fumbbl.ffb.report.bb2025.ReportPrayerWasted.class);
        bind(IReport.class, "prayersAndInducementsBought", com.fumbbl.ffb.report.bb2025.ReportPrayersAndInducementsBought.class);
        bind(IReport.class, "projectileVomit", com.fumbbl.ffb.report.bb2025.ReportProjectileVomit.class);
        bind(IReport.class, "pumpUpTheCrowdReRoll", com.fumbbl.ffb.report.bb2025.ReportPumpUpTheCrowdReRoll.class);
        bind(IReport.class, "pumpUpTheCrowdReRollLost", com.fumbbl.ffb.report.bb2025.ReportPumpUpTheCrowdReRollsLost.class);
        bind(IReport.class, "puntDirectionRoll", com.fumbbl.ffb.report.bb2025.ReportPuntDirection.class);
        bind(IReport.class, "puntDistanceRoll", com.fumbbl.ffb.report.bb2025.ReportPuntDistance.class);
        bind(IReport.class, "pushback", com.fumbbl.ffb.report.ReportPushback.class);
        bind(IReport.class, "quickSnapRoll", com.fumbbl.ffb.report.bb2025.ReportQuickSnapRoll.class);
        bind(IReport.class, "raidingParty", com.fumbbl.ffb.report.bb2025.ReportRaidingParty.class);
        bind(IReport.class, "raiseDead", com.fumbbl.ffb.report.ReportRaiseDead.class);
        bind(IReport.class, "reRoll", com.fumbbl.ffb.report.ReportReRoll.class);
        bind(IReport.class, "receiveChoice", com.fumbbl.ffb.report.ReportReceiveChoice.class);
        bind(IReport.class, "referee", com.fumbbl.ffb.report.bb2025.ReportReferee.class);
        bind(IReport.class, "regenerationRoll", com.fumbbl.ffb.report.ReportRegenerationRoll.class);
        bind(IReport.class, "rightStuffRoll", com.fumbbl.ffb.report.ReportRightStuffRoll.class);
        bind(IReport.class, "riotousRookies", com.fumbbl.ffb.report.ReportRiotousRookies.class);
        bind(IReport.class, "saboteurRoll", com.fumbbl.ffb.report.bb2025.ReportSaboteurRoll.class);
        bind(IReport.class, "scatterBall", com.fumbbl.ffb.report.ReportScatterBall.class);
        bind(IReport.class, "scatterPlayer", com.fumbbl.ffb.report.ReportScatterPlayer.class);
        bind(IReport.class, "secretWeaponBan", com.fumbbl.ffb.report.ReportSecretWeaponBan.class);
        bind(IReport.class, "selectBlitzTarget", com.fumbbl.ffb.report.bb2025.ReportSelectBlitzTarget.class);
        bind(IReport.class, "selectGazeTarget", com.fumbbl.ffb.report.bb2025.ReportSelectGazeTarget.class);
        bind(IReport.class, "showStarReRoll", com.fumbbl.ffb.report.bb2025.ReportShowStarReRoll.class);
        bind(IReport.class, "showStarReRollLost", com.fumbbl.ffb.report.bb2025.ReportShowStarReRollsLost.class);
        bind(IReport.class, "skillUse", com.fumbbl.ffb.report.ReportSkillUse.class);
        bind(IReport.class, "skillWasted", com.fumbbl.ffb.report.bb2025.ReportSkillWasted.class);
        bind(IReport.class, "solidDefenceRoll", com.fumbbl.ffb.report.bb2025.ReportSolidDefenceRoll.class);
        bind(IReport.class, "spellEffectRoll", com.fumbbl.ffb.report.ReportSpecialEffectRoll.class);
        bind(IReport.class, "stallerDetected", com.fumbbl.ffb.report.bb2025.ReportStallerDetected.class);
        bind(IReport.class, "standUpRoll", com.fumbbl.ffb.report.ReportStandUpRoll.class);
        bind(IReport.class, "startHalf", com.fumbbl.ffb.report.ReportStartHalf.class);
        bind(IReport.class, "steadyFootingRoll", com.fumbbl.ffb.report.bb2025.ReportSteadyFootingRoll.class);
        bind(IReport.class, "swarmingPlayersRoll", com.fumbbl.ffb.report.bb2025.ReportSwarmingRoll.class);
        bind(IReport.class, "swoopDirectionRoll", com.fumbbl.ffb.report.bb2025.ReportSwoopDirection.class);
        bind(IReport.class, "swoopPlayer", com.fumbbl.ffb.report.bb2025.ReportSwoopPlayer.class);
        bind(IReport.class, "teamCaptainRoll", com.fumbbl.ffb.report.bb2025.ReportTeamCaptainRoll.class);
        bind(IReport.class, "teamEvent", com.fumbbl.ffb.report.bb2025.ReportTeamEvent.class);
        bind(IReport.class, "tentaclesShadowingRoll", com.fumbbl.ffb.report.bb2025.ReportTentaclesShadowingRoll.class);
        bind(IReport.class, "thenIStartedBlastin", com.fumbbl.ffb.report.bb2025.ReportThenIStartedBlastin.class);
        bind(IReport.class, "throwAtPlayer", com.fumbbl.ffb.report.bb2025.ReportThrowAtPlayer.class);
        bind(IReport.class, "throwAtStallingPlayer", com.fumbbl.ffb.report.bb2025.ReportThrowAtStallingPlayer.class);
        bind(IReport.class, "throwIn", com.fumbbl.ffb.report.ReportThrowIn.class);
        bind(IReport.class, "throwTeamMateRoll", com.fumbbl.ffb.report.bb2025.ReportThrowTeamMateRoll.class);
        bind(IReport.class, "thrownKeg", com.fumbbl.ffb.report.bb2025.ReportThrownKeg.class);
        bind(IReport.class, "timeoutEnforced", com.fumbbl.ffb.report.ReportTimeoutEnforced.class);
        bind(IReport.class, "trapDoor", com.fumbbl.ffb.report.bb2025.ReportTrapDoor.class);
        bind(IReport.class, "turnEnd", com.fumbbl.ffb.report.bb2025.ReportTurnEnd.class);
        bind(IReport.class, "weather", com.fumbbl.ffb.report.ReportWeather.class);
        bind(IReport.class, "weatherMageResult", com.fumbbl.ffb.report.bb2025.ReportWeatherMageResult.class);
        bind(IReport.class, "weatherMageRoll", com.fumbbl.ffb.report.bb2025.ReportWeatherMageRoll.class);
        bind(IReport.class, "winnings", com.fumbbl.ffb.report.bb2025.ReportWinnings.class);
        bind(IReport.class, "wizardUse", com.fumbbl.ffb.report.ReportWizardUse.class);
    }

    private void prayerHandler() {
        bind(PrayerHandler.class, "BadHabitsHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.BadHabitsHandler.class);
        bind(PrayerHandler.class, "BlessedStatueOfNuffleHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.BlessedStatueOfNuffleHandler.class);
        bind(PrayerHandler.class, "DazzlingCatchingHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.DazzlingCatchingHandler.class);
        bind(PrayerHandler.class, "FanInteractionHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.FanInteractionHandler.class);
        bind(PrayerHandler.class, "FoulingFrenzyHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.FoulingFrenzyHandler.class);
        bind(PrayerHandler.class, "FriendsWithTheRefHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.FriendsWithTheRefHandler.class);
        bind(PrayerHandler.class, "GreasyCleatsHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.GreasyCleatsHandler.class);
        bind(PrayerHandler.class, "IntensiveTrainingHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.IntensiveTrainingHandler.class);
        bind(PrayerHandler.class, "IronManHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.IronManHandler.class);
        bind(PrayerHandler.class, "KnuckleDustersHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.KnuckleDustersHandler.class);
        bind(PrayerHandler.class, "MolesUnderThePitchHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.MolesUnderThePitchHandler.class);
        bind(PrayerHandler.class, "PerfectPassingHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.PerfectPassingHandler.class);
        bind(PrayerHandler.class, "StilettoHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.StilettoHandler.class);
        bind(PrayerHandler.class, "ThrowARockHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.ThrowARockHandler.class);
        bind(PrayerHandler.class, "TreacherousTrapdoorHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.TreacherousTrapdoorHandler.class);
        bind(PrayerHandler.class, "UnderScrutinyHandler", com.fumbbl.ffb.server.inducements.bb2025.prayers.UnderScrutinyHandler.class);
    }

    // Restore keys only. Action-only handlers require live arguments. Bomb and ThrowARock
    // use the plain handlers previously selected over the modifier and stalling variants.
    private void injuryTypeServer() {
        bind(InjuryTypeServer.class, "BallAndChain", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBallAndChain.class);
        bind(InjuryTypeServer.class, "Bitten", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBitten.class);
        bind(InjuryTypeServer.class, "Block", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBlock.class);
        bind(InjuryTypeServer.class, "BlockProne", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBlockProne.class);
        bind(InjuryTypeServer.class, "BlockProneForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBlockProneForSpp.class);
        bind(InjuryTypeServer.class, "BlockStunned", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBlockStunned.class);
        bind(InjuryTypeServer.class, "BlockStunnedForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBlockStunnedForSpp.class);
        bind(InjuryTypeServer.class, "Bomb", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBomb.class);
        bind(InjuryTypeServer.class, "BombForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBombWithModifierForSpp.class);
        bind(InjuryTypeServer.class, "BreatheFire", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBreatheFire.class);
        bind(InjuryTypeServer.class, "BreatheFireForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBreatheFireForSpp.class);
        bind(InjuryTypeServer.class, "Chainsaw", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeChainsaw.class);
        bind(InjuryTypeServer.class, "ChainsawForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeChainsawForSpp.class);
        bind(InjuryTypeServer.class, "CrowdPush", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeCrowdPush.class);
        bind(InjuryTypeServer.class, "CrowdPushForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeCrowdPushForSpp.class);
        bind(InjuryTypeServer.class, "DropDodge", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeDropDodge.class);
        bind(InjuryTypeServer.class, "DropDodgeForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeDropDodgeForSpp.class);
        bind(InjuryTypeServer.class, "DropGFI", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeDropGFI.class);
        bind(InjuryTypeServer.class, "DropJump", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeDropJump.class);
        bind(InjuryTypeServer.class, "EatPlayer", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeEatPlayer.class);
        bind(InjuryTypeServer.class, "Fireball", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeFireball.class);
        bind(InjuryTypeServer.class, "KTMCrowd", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeKTMCrowd.class);
        bind(InjuryTypeServer.class, "KTMFumbleApoKoInjury", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeFumbledKtmApoKo.class);
        bind(InjuryTypeServer.class, "KTMFumbleInjury", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeFumbledKtm.class);
        bind(InjuryTypeServer.class, "KegHit", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeKegHit.class);
        bind(InjuryTypeServer.class, "Lightning", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeLightning.class);
        bind(InjuryTypeServer.class, "PilingOnArmour", com.fumbbl.ffb.server.injury.injuryType.InjuryTypePilingOnArmour.class);
        bind(InjuryTypeServer.class, "PilingOnInjury", com.fumbbl.ffb.server.injury.injuryType.InjuryTypePilingOnInjury.class);
        bind(InjuryTypeServer.class, "ProjectileVomit", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeProjectileVomit.class);
        bind(InjuryTypeServer.class, "QuickBite", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeQuickBite.class);
        bind(InjuryTypeServer.class, "Sabotaged", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeSabotaged.class);
        bind(InjuryTypeServer.class, "Saboteur", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeSaboteur.class);
        bind(InjuryTypeServer.class, "TTMHitPlayer", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeTTMHitPlayer.class);
        bind(InjuryTypeServer.class, "TTMHitPlayerForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeTTMHitPlayerForSpp.class);
        bind(InjuryTypeServer.class, "TTMLanding", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeTTMLanding.class);
        bind(InjuryTypeServer.class, "ThenIStartedBlastin", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeThenIStartedBlastin.class);
        bind(InjuryTypeServer.class, "ThrowARock", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeThrowARock.class);
        bind(InjuryTypeServer.class, "TrapDoorFall", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeTrapDoorFall.class);
        bind(InjuryTypeServer.class, "TrapDoorFallForSpp", com.fumbbl.ffb.server.injury.injuryType.InjuryTypeTrapDoorFallForSpp.class);
    }

    private void skillBehaviour() {
        bind(SkillBehaviour.class, "AgilityIncrease", com.fumbbl.ffb.server.skillbehaviour.bb2025.AgilityIncreaseBehaviour.class);
        bind(SkillBehaviour.class, "AnimalSavagery", com.fumbbl.ffb.server.skillbehaviour.bb2025.AnimalSavageryBehaviour.class);
        bind(SkillBehaviour.class, "Animosity", com.fumbbl.ffb.server.skillbehaviour.bb2025.AnimosityBehaviour.class);
        bind(SkillBehaviour.class, "ArmourIncrease", com.fumbbl.ffb.server.skillbehaviour.bb2025.ArmourIncreaseBehaviour.class);
        bind(SkillBehaviour.class, "BlindRage", com.fumbbl.ffb.server.skillbehaviour.bb2025.BlindRageBehaviour.class);
        bind(SkillBehaviour.class, "Bloodlust", com.fumbbl.ffb.server.skillbehaviour.bb2025.BloodLustBehaviour.class);
        bind(SkillBehaviour.class, "Bombardier", com.fumbbl.ffb.server.skillbehaviour.bb2025.BombardierBehaviour.class);
        bind(SkillBehaviour.class, "BoneHead", com.fumbbl.ffb.server.skillbehaviour.bb2025.BoneHeadBehaviour.class);
        bind(SkillBehaviour.class, "Bullseye", com.fumbbl.ffb.server.skillbehaviour.bb2025.BullseyeBehaviour.class);
        bind(SkillBehaviour.class, "Catch", com.fumbbl.ffb.server.skillbehaviour.bb2025.CatchBehaviour.class);
        bind(SkillBehaviour.class, "CrushingBlow", com.fumbbl.ffb.server.skillbehaviour.bb2025.CrushingBlowBehaviour.class);
        bind(SkillBehaviour.class, "Dauntless", com.fumbbl.ffb.server.skillbehaviour.bb2025.DauntlessBehaviour.class);
        bind(SkillBehaviour.class, "DivingTackle", com.fumbbl.ffb.server.skillbehaviour.bb2025.DivingTackleBehaviour.class);
        bind(SkillBehaviour.class, "Dodge", com.fumbbl.ffb.server.skillbehaviour.bb2025.DodgeBehaviour.class);
        bind(SkillBehaviour.class, "DumpOff", com.fumbbl.ffb.server.skillbehaviour.bb2025.DumpOffBehaviour.class);
        bind(SkillBehaviour.class, "DwarfenGrit", com.fumbbl.ffb.server.skillbehaviour.bb2025.DwarfenGritBehaviour.class);
        bind(SkillBehaviour.class, "DwarvenScourge", com.fumbbl.ffb.server.skillbehaviour.bb2025.DwarvenScourgeBehaviour.class);
        bind(SkillBehaviour.class, "EyeGouge", com.fumbbl.ffb.server.skillbehaviour.bb2025.EyeGougeBehaviour.class);
        bind(SkillBehaviour.class, "FoulAppearance", com.fumbbl.ffb.server.skillbehaviour.bb2025.FoulAppearanceBehaviour.class);
        bind(SkillBehaviour.class, "Grab", com.fumbbl.ffb.server.skillbehaviour.bb2025.GrabBehaviour.class);
        bind(SkillBehaviour.class, "Horns", com.fumbbl.ffb.server.skillbehaviour.common.HornsBehaviour.class);
        bind(SkillBehaviour.class, "Indomitable", com.fumbbl.ffb.server.skillbehaviour.bb2025.IndomitableBehaviour.class);
        bind(SkillBehaviour.class, "Juggernaut", com.fumbbl.ffb.server.skillbehaviour.bb2025.JuggernautBehaviour.class);
        bind(SkillBehaviour.class, "JumpUp", com.fumbbl.ffb.server.skillbehaviour.bb2025.JumpUpBehaviour.class);
        bind(SkillBehaviour.class, "KrumpAndSmash", com.fumbbl.ffb.server.skillbehaviour.bb2025.KrumpAndSmashBehaviour.class);
        bind(SkillBehaviour.class, "LoneFouler", com.fumbbl.ffb.server.skillbehaviour.bb2025.LoneFoulerBehaviour.class);
        bind(SkillBehaviour.class, "MasterAssassin", com.fumbbl.ffb.server.skillbehaviour.bb2025.MasterAssassinBehaviour.class);
        bind(SkillBehaviour.class, "MonstrousMouth", com.fumbbl.ffb.server.skillbehaviour.bb2025.MonstrousMouthBehaviour.class);
        bind(SkillBehaviour.class, "MovementIncrease", com.fumbbl.ffb.server.skillbehaviour.bb2025.MovementIncreaseBehaviour.class);
        bind(SkillBehaviour.class, "OldPro", com.fumbbl.ffb.server.skillbehaviour.bb2025.OldProBehaviour.class);
        bind(SkillBehaviour.class, "Pass", com.fumbbl.ffb.server.skillbehaviour.bb2025.PassBehaviour.class);
        bind(SkillBehaviour.class, "PassingIncrease", com.fumbbl.ffb.server.skillbehaviour.bb2025.PassingIncreaseBehaviour.class);
        bind(SkillBehaviour.class, "Ram", com.fumbbl.ffb.server.skillbehaviour.bb2025.RamBehaviour.class);
        bind(SkillBehaviour.class, "ReallyStupid", com.fumbbl.ffb.server.skillbehaviour.bb2025.ReallyStupidBehaviour.class);
        bind(SkillBehaviour.class, "Saboteur", com.fumbbl.ffb.server.skillbehaviour.bb2025.SaboteurBehaviour.class);
        bind(SkillBehaviour.class, "SavageMauling", com.fumbbl.ffb.server.skillbehaviour.bb2025.SavageMaulingBehaviour.class);
        bind(SkillBehaviour.class, "Shadowing", com.fumbbl.ffb.server.skillbehaviour.bb2025.ShadowingBehaviour.class);
        bind(SkillBehaviour.class, "Sidestep", com.fumbbl.ffb.server.skillbehaviour.bb2025.SidestepBehaviour.class);
        bind(SkillBehaviour.class, "Slayer", com.fumbbl.ffb.server.skillbehaviour.bb2025.SlayerBehaviour.class);
        bind(SkillBehaviour.class, "SneakyGit", com.fumbbl.ffb.server.skillbehaviour.bb2025.SneakyGitBehaviour.class);
        bind(SkillBehaviour.class, "Stab", com.fumbbl.ffb.server.skillbehaviour.bb2025.StabBehaviour.class);
        bind(SkillBehaviour.class, "StandFirm", com.fumbbl.ffb.server.skillbehaviour.bb2025.StandFirmBehaviour.class);
        bind(SkillBehaviour.class, "StrengthIncrease", com.fumbbl.ffb.server.skillbehaviour.bb2025.StrengthIncreaseBehaviour.class);
        bind(SkillBehaviour.class, "Swoop", com.fumbbl.ffb.server.skillbehaviour.bb2025.SwoopBehaviour.class);
        bind(SkillBehaviour.class, "TakeRoot", com.fumbbl.ffb.server.skillbehaviour.bb2025.TakeRootBehaviour.class);
        bind(SkillBehaviour.class, "Tentacles", com.fumbbl.ffb.server.skillbehaviour.bb2025.TentaclesBehaviour.class);
        bind(SkillBehaviour.class, "TheBallista", com.fumbbl.ffb.server.skillbehaviour.bb2025.TheBallistaBehaviour.class);
        bind(SkillBehaviour.class, "ThrowTeamMate", com.fumbbl.ffb.server.skillbehaviour.bb2025.ThrowTeamMateBehaviour.class);
        bind(SkillBehaviour.class, "ToxinConnoisseur", com.fumbbl.ffb.server.skillbehaviour.bb2025.ToxinConnoisseurBehaviour.class);
        bind(SkillBehaviour.class, "UnchannelledFury", com.fumbbl.ffb.server.skillbehaviour.bb2025.UnchannelledFuryBehaviour.class);
        bind(SkillBehaviour.class, "WatchOut", com.fumbbl.ffb.server.skillbehaviour.bb2025.WatchOutBehaviour.class);
        bind(SkillBehaviour.class, "Wrestle", com.fumbbl.ffb.server.skillbehaviour.bb2025.WrestleBehaviour.class);
    }

    private void conditionalModelChangeObserver() {
        bind(ConditionalModelChangeObserver.class, "CarriedPlayerCoordinateObserver", com.fumbbl.ffb.server.model.change.CarriedPlayerCoordinateObserver.class);
        bind(ConditionalModelChangeObserver.class, "ChompRemovalObserver", com.fumbbl.ffb.server.model.change.ChompRemovalObserver.class);
    }

    private void deferredCommand() {
        bind(DeferredCommand.class, "ANIMAL_SAVAGERY_CANCEL_ACTION", com.fumbbl.ffb.server.step.bb2025.command.AnimalSavageryCancelActionCommand.class);
        bind(DeferredCommand.class, "ANIMAL_SAVAGERY_CONTROL", com.fumbbl.ffb.server.step.bb2025.command.AnimalSavageryControlCommand.class);
        bind(DeferredCommand.class, "DROP_PLAYER", com.fumbbl.ffb.server.step.bb2025.command.DropPlayerCommand.class);
        bind(DeferredCommand.class, "DROP_PLAYER_FROM_BOMB", com.fumbbl.ffb.server.step.bb2025.command.DropPlayerFromBombCommand.class);
        bind(DeferredCommand.class, "HIT_PLAYER", com.fumbbl.ffb.server.step.bb2025.command.HitPlayerTurnOverCommand.class);
        bind(DeferredCommand.class, "RIGHT_STUFF", com.fumbbl.ffb.server.step.bb2025.command.RightStuffCommand.class);
        bind(DeferredCommand.class, "STAND_UP", com.fumbbl.ffb.server.step.bb2025.command.StandingUpCommand.class);
    }

    private void steps() {
        bind(IStep.class, "allYouCanEat", com.fumbbl.ffb.server.step.bb2025.pass.StepAllYouCanEat.class);
        bind(IStep.class, "alwaysHungry", com.fumbbl.ffb.server.step.bb2025.ttm.StepAlwaysHungry.class);
        bind(IStep.class, "animalSavagery", com.fumbbl.ffb.server.step.bb2025.shared.StepAnimalSavagery.class);
        bind(IStep.class, "animosity", com.fumbbl.ffb.server.step.action.pass.StepAnimosity.class);
        bind(IStep.class, "apothecary", com.fumbbl.ffb.server.step.bb2025.shared.StepApothecary.class);
        bind(IStep.class, "apothecaryMultiple", com.fumbbl.ffb.server.step.bb2025.mutliblock.StepApothecaryMultiple.class);
        bind(IStep.class, "applyKickoffResult", com.fumbbl.ffb.server.step.bb2025.kickoff.StepApplyKickoffResult.class);
        bind(IStep.class, "assignTouchdowns", com.fumbbl.ffb.server.step.bb2025.end.StepAssignTouchdowns.class);
        bind(IStep.class, "autoGazeZoat", com.fumbbl.ffb.server.step.bb2025.StepAutoGazeZoat.class);
        bind(IStep.class, "balefulHex", com.fumbbl.ffb.server.step.bb2025.StepBalefulHex.class);
        bind(IStep.class, "blackInk", com.fumbbl.ffb.server.step.bb2025.StepBlackInk.class);
        bind(IStep.class, "blitzTurn", com.fumbbl.ffb.server.step.bb2025.kickoff.StepBlitzTurn.class);
        bind(IStep.class, "blockBallAndChain", com.fumbbl.ffb.server.step.bb2025.block.StepBlockBallAndChain.class);
        bind(IStep.class, "blockChainsaw", com.fumbbl.ffb.server.step.bb2025.block.StepBlockChainsaw.class);
        bind(IStep.class, "blockChoice", com.fumbbl.ffb.server.step.bb2025.block.StepBlockChoice.class);
        bind(IStep.class, "blockDodge", com.fumbbl.ffb.server.step.bb2025.block.StepBlockDodge.class);
        bind(IStep.class, "blockRoll", com.fumbbl.ffb.server.step.bb2025.block.StepBlockRoll.class);
        bind(IStep.class, "blockRollMultiple", com.fumbbl.ffb.server.step.bb2025.mutliblock.StepBlockRollMultiple.class);
        bind(IStep.class, "blockStatistics", com.fumbbl.ffb.server.step.action.block.StepBlockStatistics.class);
        bind(IStep.class, "bloodLust", com.fumbbl.ffb.server.step.bb2025.shared.StepBloodLust.class);
        bind(IStep.class, "bombardier", com.fumbbl.ffb.server.step.action.pass.StepBombardier.class);
        bind(IStep.class, "boneHead", com.fumbbl.ffb.server.step.action.common.StepBoneHead.class);
        bind(IStep.class, "bothDown", com.fumbbl.ffb.server.step.bb2025.block.StepBothDown.class);
        bind(IStep.class, "breatheFire", com.fumbbl.ffb.server.step.bb2025.block.StepBreatheFire.class);
        bind(IStep.class, "bribes", com.fumbbl.ffb.server.step.bb2025.foul.StepBribes.class);
        bind(IStep.class, "buyInducements", com.fumbbl.ffb.server.step.bb2025.start.StepBuyInducements.class);
        bind(IStep.class, "catchOfTheDay", com.fumbbl.ffb.server.step.bb2025.StepCatchOfTheDay.class);
        bind(IStep.class, "catchScatterThrowIn", com.fumbbl.ffb.server.step.bb2025.shared.StepCatchScatterThrowIn.class);
        bind(IStep.class, "chomp", com.fumbbl.ffb.server.step.bb2025.block.StepChomp.class);
        bind(IStep.class, "coinChoice", com.fumbbl.ffb.server.step.phase.kickoff.StepCoinChoice.class);
        bind(IStep.class, "consumeParameter", com.fumbbl.ffb.server.step.bb2025.shared.StepConsumeParameter.class);
        bind(IStep.class, "dauntless", com.fumbbl.ffb.server.step.action.block.StepDauntless.class);
        bind(IStep.class, "dauntlessMultiple", com.fumbbl.ffb.server.step.bb2025.multiblock.StepDauntlessMultiple.class);
        bind(IStep.class, "dedicatedFans", com.fumbbl.ffb.server.step.bb2025.end.StepDedicatedFans.class);
        bind(IStep.class, "dispatchDumpOff", com.fumbbl.ffb.server.step.bb2025.multiblock.StepDispatchDumpOff.class);
        bind(IStep.class, "dispatchPassing", com.fumbbl.ffb.server.step.action.pass.StepDispatchPassing.class);
        bind(IStep.class, "dispatchScatterPlayer", com.fumbbl.ffb.server.step.bb2025.ttm.StepDispatchScatterPlayer.class);
        bind(IStep.class, "divingTackle", com.fumbbl.ffb.server.step.action.move.StepDivingTackle.class);
        bind(IStep.class, "doubleStrength", com.fumbbl.ffb.server.step.bb2025.multiblock.StepDoubleStrength.class);
        bind(IStep.class, "dropDivingTackler", com.fumbbl.ffb.server.step.bb2025.move.StepDropDivingTackler.class);
        entries.add(new Entry(new Key(IStep.class, "dropFallingPlayers"), com.fumbbl.ffb.server.step.bb2025.shared.StepDropFallingPlayers.class, Kind.DEFAULT));
        bind(IStep.class, "dropPileDriverPlayer", com.fumbbl.ffb.server.step.bb2025.StepDropActingPlayer.class);
        bind(IStep.class, "dumpOff", com.fumbbl.ffb.server.step.action.block.StepDumpOff.class);
        bind(IStep.class, "dwarfenWisdom", com.fumbbl.ffb.server.step.bb2025.kickoff.StepDwarfenWisdom.class);
        bind(IStep.class, "eatTeamMate", com.fumbbl.ffb.server.step.action.ttm.StepEatTeamMate.class);
        bind(IStep.class, "ejectPlayer", com.fumbbl.ffb.server.step.bb2025.foul.StepEjectPlayer.class);
        bind(IStep.class, "endBlocking", com.fumbbl.ffb.server.step.bb2025.block.StepEndBlocking.class);
        bind(IStep.class, "endBomb", com.fumbbl.ffb.server.step.bb2025.special.StepEndBomb.class);
        bind(IStep.class, "endFeeding", com.fumbbl.ffb.server.step.bb2025.shared.StepEndFeeding.class);
        bind(IStep.class, "endFouling", com.fumbbl.ffb.server.step.bb2025.foul.StepEndFouling.class);
        bind(IStep.class, "endFuriousOutburst", com.fumbbl.ffb.server.step.bb2025.StepEndFuriousOutburst.class);
        bind(IStep.class, "endGame", com.fumbbl.ffb.server.step.game.end.StepEndGame.class);
        bind(IStep.class, "endInducement", com.fumbbl.ffb.server.step.bb2025.inducements.StepEndInducement.class);
        bind(IStep.class, "endKickTeamMate", com.fumbbl.ffb.server.step.action.ktm.StepEndKickTeamMate.class);
        bind(IStep.class, "endKickoff", com.fumbbl.ffb.server.step.phase.kickoff.StepEndKickoff.class);
        bind(IStep.class, "endMoving", com.fumbbl.ffb.server.step.bb2025.move.StepEndMoving.class);
        bind(IStep.class, "endPassing", com.fumbbl.ffb.server.step.bb2025.pass.StepEndPassing.class);
        bind(IStep.class, "endPunt", com.fumbbl.ffb.server.step.bb2025.punt.StepEndPunt.class);
        bind(IStep.class, "endScatterPlayer", com.fumbbl.ffb.server.step.bb2025.ttm.StepEndScatterPlayer.class);
        bind(IStep.class, "endSelecting", com.fumbbl.ffb.server.step.bb2025.shared.StepEndSelecting.class);
        bind(IStep.class, "endThenIStartedBlastin", com.fumbbl.ffb.server.step.bb2025.StepEndThenIStartedBlastin.class);
        bind(IStep.class, "endThrowKeg", com.fumbbl.ffb.server.step.bb2025.StepEndThrowKeg.class);
        bind(IStep.class, "endThrowTeamMate", com.fumbbl.ffb.server.step.bb2025.ttm.StepEndThrowTeamMate.class);
        bind(IStep.class, "endTurn", com.fumbbl.ffb.server.step.bb2025.StepEndTurn.class);
        bind(IStep.class, "fallDown", com.fumbbl.ffb.server.step.bb2025.move.StepFallDown.class);
        bind(IStep.class, "firstMoveFuriousOutburst", com.fumbbl.ffb.server.step.bb2025.StepFirstMoveFuriousOutburst.class);
        bind(IStep.class, "followup", com.fumbbl.ffb.server.step.bb2025.block.StepFollowup.class);
        bind(IStep.class, "forgoneStalling", com.fumbbl.ffb.server.step.bb2025.shared.StepForgoneStalling.class);
        bind(IStep.class, "foul", com.fumbbl.ffb.server.step.bb2025.foul.StepFoul.class);
        bind(IStep.class, "foulAppearance", com.fumbbl.ffb.server.step.bb2025.StepFoulAppearance.class);
        bind(IStep.class, "foulAppearanceMultiple", com.fumbbl.ffb.server.step.bb2025.multiblock.StepFoulAppearanceMultiple.class);
        bind(IStep.class, "foulChainsaw", com.fumbbl.ffb.server.step.bb2025.foul.StepFoulChainsaw.class);
        bind(IStep.class, "gettingEven", com.fumbbl.ffb.server.step.bb2025.shared.StepGettingEven.class);
        bind(IStep.class, "goForIt", com.fumbbl.ffb.server.step.bb2025.move.StepGoForIt.class);
        bind(IStep.class, "gotoLabel", com.fumbbl.ffb.server.step.StepGotoLabel.class);
        bind(IStep.class, "hailMaryPass", com.fumbbl.ffb.server.step.bb2025.pass.StepHailMaryPass.class);
        entries.add(new Entry(new Key(IStep.class, "handOver"), com.fumbbl.ffb.server.step.bb2025.pass.StepHandOver.class, Kind.DEFAULT));
        bind(IStep.class, "handleDropPlayerContext", com.fumbbl.ffb.server.step.bb2025.shared.StepHandleDropPlayerContext.class);
        bind(IStep.class, "hitAndRun", com.fumbbl.ffb.server.step.bb2025.block.StepHitAndRun.class);
        bind(IStep.class, "horns", com.fumbbl.ffb.server.step.action.block.StepHorns.class);
        bind(IStep.class, "hypnoticGaze", com.fumbbl.ffb.server.step.bb2025.move.StepHypnoticGaze.class);
        bind(IStep.class, "illCarryYou", com.fumbbl.ffb.server.step.bb2025.StepIllCarryYou.class);
        bind(IStep.class, "initActivation", com.fumbbl.ffb.server.step.bb2025.shared.StepInitActivation.class);
        bind(IStep.class, "initBlocking", com.fumbbl.ffb.server.step.bb2025.block.StepInitBlocking.class);
        bind(IStep.class, "initBomb", com.fumbbl.ffb.server.step.bb2025.special.StepInitBomb.class);
        bind(IStep.class, "initEndGame", com.fumbbl.ffb.server.step.bb2025.end.StepInitEndGame.class);
        bind(IStep.class, "initFeeding", com.fumbbl.ffb.server.step.bb2025.shared.StepInitFeeding.class);
        bind(IStep.class, "initFouling", com.fumbbl.ffb.server.step.bb2025.foul.StepInitFouling.class);
        bind(IStep.class, "initFuriousOutburst", com.fumbbl.ffb.server.step.bb2025.StepInitFuriousOutburst.class);
        bind(IStep.class, "initInducement", com.fumbbl.ffb.server.step.bb2025.inducements.StepInitInducement.class);
        bind(IStep.class, "initKickTeamMate", com.fumbbl.ffb.server.step.action.ktm.StepInitKickTeamMate.class);
        bind(IStep.class, "initKickoff", com.fumbbl.ffb.server.step.bb2025.kickoff.StepInitKickoff.class);
        bind(IStep.class, "initLookIntoMyEyes", com.fumbbl.ffb.server.step.bb2025.StepInitLookIntoMyEyes.class);
        bind(IStep.class, "initMoving", com.fumbbl.ffb.server.step.bb2025.move.StepInitMoving.class);
        bind(IStep.class, "initPassing", com.fumbbl.ffb.server.step.bb2025.pass.StepInitPassing.class);
        bind(IStep.class, "initPunt", com.fumbbl.ffb.server.step.bb2025.punt.StepInitPunt.class);
        bind(IStep.class, "initScatterPlayer", com.fumbbl.ffb.server.step.bb2025.ttm.StepInitScatterPlayer.class);
        bind(IStep.class, "initSelecting", com.fumbbl.ffb.server.step.bb2025.shared.StepInitSelecting.class);
        bind(IStep.class, "initStartGame", com.fumbbl.ffb.server.step.game.start.StepInitStartGame.class);
        bind(IStep.class, "initThrowTeamMate", com.fumbbl.ffb.server.step.bb2025.ttm.StepInitThrowTeamMate.class);
        bind(IStep.class, "intercept", com.fumbbl.ffb.server.step.bb2025.pass.StepIntercept.class);
        bind(IStep.class, "juggernaut", com.fumbbl.ffb.server.step.action.block.StepJuggernaut.class);
        bind(IStep.class, "jumpUp", com.fumbbl.ffb.server.step.action.select.StepJumpUp.class);
        bind(IStep.class, "kickTeamMate", com.fumbbl.ffb.server.step.action.ktm.StepKickTeamMate.class);
        bind(IStep.class, "kickTeamMateDoubleRolled", com.fumbbl.ffb.server.step.action.ktm.StepKickTeamMateDoubleRolled.class);
        bind(IStep.class, "kickoff", com.fumbbl.ffb.server.step.bb2025.kickoff.StepKickoff.class);
        bind(IStep.class, "kickoffAnimation", com.fumbbl.ffb.server.step.phase.kickoff.StepKickoffAnimation.class);
        bind(IStep.class, "kickoffResultRoll", com.fumbbl.ffb.server.step.bb2025.kickoff.StepKickoffResultRoll.class);
        bind(IStep.class, "kickoffReturn", com.fumbbl.ffb.server.step.bb2025.kickoff.StepKickoffReturn.class);
        bind(IStep.class, "kickoffScatterRoll", com.fumbbl.ffb.server.step.bb2025.kickoff.StepKickoffScatterRoll.class);
        bind(IStep.class, "kickoffScatterRollAskAfter", com.fumbbl.ffb.server.step.bb2025.kickoff.StepKickoffScatterRollAskAfter.class);
        bind(IStep.class, "leap", com.fumbbl.ffb.server.step.bb2025.move.StepJump.class);
        bind(IStep.class, "lookIntoMyEyes", com.fumbbl.ffb.server.step.bb2025.StepLookIntoMyEyes.class);
        bind(IStep.class, "masterChef", com.fumbbl.ffb.server.step.bb2025.start.StepMasterChef.class);
        bind(IStep.class, "missedPass", com.fumbbl.ffb.server.step.bb2025.pass.StepMissedPass.class);
        bind(IStep.class, "move", com.fumbbl.ffb.server.step.bb2025.move.StepMove.class);
        bind(IStep.class, "moveBallAndChain", com.fumbbl.ffb.server.step.bb2025.move.StepMoveBallAndChain.class);
        bind(IStep.class, "moveDodge", com.fumbbl.ffb.server.step.bb2025.move.StepMoveDodge.class);
        bind(IStep.class, "multiBlockFork", com.fumbbl.ffb.server.step.bb2025.mutliblock.StepMultipleBlockFork.class);
        bind(IStep.class, "mvp", com.fumbbl.ffb.server.step.bb2025.end.StepMvp.class);
        bind(IStep.class, "nextStep", com.fumbbl.ffb.server.step.StepNextStep.class);
        bind(IStep.class, "nextStepAndRepeat", com.fumbbl.ffb.server.step.StepNextStepAndRepeat.class);
        bind(IStep.class, "pass", com.fumbbl.ffb.server.step.bb2025.pass.StepPass.class);
        bind(IStep.class, "passBlock", com.fumbbl.ffb.server.step.bb2025.pass.StepPassBlock.class);
        bind(IStep.class, "penaltyShootout", com.fumbbl.ffb.server.step.bb2025.end.StepPenaltyShootout.class);
        bind(IStep.class, "pettyCash", com.fumbbl.ffb.server.step.bb2025.start.StepPettyCash.class);
        bind(IStep.class, "pickMeUp", com.fumbbl.ffb.server.step.bb2025.shared.StepPickMeUp.class);
        bind(IStep.class, "pickUp", com.fumbbl.ffb.server.step.bb2025.move.StepPickUp.class);
        bind(IStep.class, "pileDriver", com.fumbbl.ffb.server.step.bb2025.foul.StepPileDriver.class);
        bind(IStep.class, "placeBall", com.fumbbl.ffb.server.step.bb2025.shared.StepPlaceBall.class);
        bind(IStep.class, "placeCarriedPlayer", com.fumbbl.ffb.server.step.bb2025.StepPlaceCarriedPlayer.class);
        bind(IStep.class, "playerLoss", com.fumbbl.ffb.server.step.bb2025.end.StepPlayerLoss.class);
        bind(IStep.class, "prayer", com.fumbbl.ffb.server.step.bb2025.StepPrayer.class);
        bind(IStep.class, "prayers", com.fumbbl.ffb.server.step.bb2025.start.StepPrayers.class);
        bind(IStep.class, "pro", com.fumbbl.ffb.server.step.bb2025.StepPro.class);
        bind(IStep.class, "projectileVomit", com.fumbbl.ffb.server.step.bb2025.block.StepProjectileVomit.class);
        bind(IStep.class, "puntDirection", com.fumbbl.ffb.server.step.bb2025.punt.StepPuntDirection.class);
        bind(IStep.class, "puntDistance", com.fumbbl.ffb.server.step.bb2025.punt.StepPuntDistance.class);
        bind(IStep.class, "pushback", com.fumbbl.ffb.server.step.bb2025.block.StepPushback.class);
        bind(IStep.class, "quickBite", com.fumbbl.ffb.server.step.bb2025.StepQuickBite.class);
        bind(IStep.class, "raidingParty", com.fumbbl.ffb.server.step.bb2025.StepRaidingParty.class);
        bind(IStep.class, "reallyStupid", com.fumbbl.ffb.server.step.action.common.StepReallyStupid.class);
        bind(IStep.class, "receiveChoice", com.fumbbl.ffb.server.step.phase.kickoff.StepReceiveChoice.class);
        bind(IStep.class, "recheckExplodeSkill", com.fumbbl.ffb.server.step.bb2025.special.StepRecheckExplodeSkill.class);
        bind(IStep.class, "referee", com.fumbbl.ffb.server.step.action.foul.StepReferee.class);
        bind(IStep.class, "removeTargetSelectionState", com.fumbbl.ffb.server.step.bb2025.blitz.StepRemoveTargetSelectionState.class);
        bind(IStep.class, "resetFumblerooskie", com.fumbbl.ffb.server.step.bb2025.move.StepResetFumblerooskie.class);
        bind(IStep.class, "resetToMove", com.fumbbl.ffb.server.step.StepResetToMove.class);
        bind(IStep.class, "resolveBomb", com.fumbbl.ffb.server.step.bb2025.special.StepResolveBomb.class);
        bind(IStep.class, "resolvePass", com.fumbbl.ffb.server.step.bb2025.pass.StepResolvePass.class);
        bind(IStep.class, "rightStuff", com.fumbbl.ffb.server.step.bb2025.ttm.StepRightStuff.class);
        bind(IStep.class, "riotousRookies", com.fumbbl.ffb.server.step.phase.inducement.StepRiotousRookies.class);
        bind(IStep.class, "secondMoveFuriousOutburst", com.fumbbl.ffb.server.step.bb2025.StepSecondMoveFuriousOutburst.class);
        bind(IStep.class, "selectBlitzTarget", com.fumbbl.ffb.server.step.bb2025.StepSelectBlitzTarget.class);
        bind(IStep.class, "selectBlitzTargetEnd", com.fumbbl.ffb.server.step.bb2025.blitz.StepSelectBlitzTargetEnd.class);
        bind(IStep.class, "setDefender", com.fumbbl.ffb.server.step.bb2025.shared.StepSetDefender.class);
        bind(IStep.class, "setup", com.fumbbl.ffb.server.step.bb2025.kickoff.StepSetup.class);
        bind(IStep.class, "shadowing", com.fumbbl.ffb.server.step.bb2025.move.StepShadowing.class);
        bind(IStep.class, "specialEffect", com.fumbbl.ffb.server.step.bb2025.special.StepSpecialEffect.class);
        bind(IStep.class, "spectators", com.fumbbl.ffb.server.step.bb2025.start.StepSpectators.class);
        bind(IStep.class, "stab", com.fumbbl.ffb.server.step.action.block.StepStab.class);
        bind(IStep.class, "stallingPlayer", com.fumbbl.ffb.server.step.bb2025.shared.StepStallingPlayer.class);
        bind(IStep.class, "standUp", com.fumbbl.ffb.server.step.bb2025.move.StepStandUp.class);
        bind(IStep.class, "steadyFooting", com.fumbbl.ffb.server.step.bb2025.shared.StepSteadyFooting.class);
        bind(IStep.class, "swarming", com.fumbbl.ffb.server.step.bb2025.kickoff.StepSwarming.class);
        bind(IStep.class, "swoop", com.fumbbl.ffb.server.step.bb2025.ttm.StepSwoop.class);
        bind(IStep.class, "takeRoot", com.fumbbl.ffb.server.step.bb2025.shared.StepTakeRoot.class);
        bind(IStep.class, "tentacles", com.fumbbl.ffb.server.step.bb2025.move.StepTentacles.class);
        bind(IStep.class, "thenIStartedBlastin", com.fumbbl.ffb.server.step.bb2025.StepThenIStartedBlastin.class);
        bind(IStep.class, "throwARock", com.fumbbl.ffb.server.step.bb2025.inducements.StepThrowARock.class);
        bind(IStep.class, "throwKeg", com.fumbbl.ffb.server.step.bb2025.StepThrowKeg.class);
        bind(IStep.class, "throwTeamMate", com.fumbbl.ffb.server.step.bb2025.ttm.StepThrowTeamMate.class);
        bind(IStep.class, "touchback", com.fumbbl.ffb.server.step.bb2025.kickoff.StepTouchback.class);
        bind(IStep.class, "trapDoor", com.fumbbl.ffb.server.step.bb2025.move.StepTrapDoor.class);
        bind(IStep.class, "treacherous", com.fumbbl.ffb.server.step.bb2025.StepTreacherous.class);
        bind(IStep.class, "trickster", com.fumbbl.ffb.server.step.bb2025.block.StepTrickster.class);
        bind(IStep.class, "unchannelledFury", com.fumbbl.ffb.server.step.bb2025.StepUnchannelledFury.class);
        bind(IStep.class, "weather", com.fumbbl.ffb.server.step.game.start.StepWeather.class);
        bind(IStep.class, "weatherMage", com.fumbbl.ffb.server.step.bb2025.inducements.StepWeatherMage.class);
        bind(IStep.class, "winnings", com.fumbbl.ffb.server.step.bb2025.end.StepWinnings.class);
        bind(IStep.class, "wisdomOfTheWhiteDwarf", com.fumbbl.ffb.server.step.bb2025.StepWisdomOfTheWhiteDwarf.class);
        bind(IStep.class, "wizard", com.fumbbl.ffb.server.step.bb2025.StepWizard.class);
        bind(IStep.class, "wrestle", com.fumbbl.ffb.server.step.action.block.StepWrestle.class);
    }

    private void sequenceGenerator() {
        bind(SequenceGenerator.class, "AutoGazeZoat", com.fumbbl.ffb.server.step.generator.bb2025.AutoGazeZoat.class);
        bind(SequenceGenerator.class, "BalefulHex", com.fumbbl.ffb.server.step.generator.bb2025.BalefulHex.class);
        bind(SequenceGenerator.class, "BlackInk", com.fumbbl.ffb.server.step.generator.bb2025.BlackInk.class);
        bind(SequenceGenerator.class, "BlitzBlock", com.fumbbl.ffb.server.step.generator.bb2025.BlitzBlock.class);
        bind(SequenceGenerator.class, "BlitzMove", com.fumbbl.ffb.server.step.generator.bb2025.BlitzMove.class);
        bind(SequenceGenerator.class, "Block", com.fumbbl.ffb.server.step.generator.bb2025.Block.class);
        bind(SequenceGenerator.class, "Bomb", com.fumbbl.ffb.server.step.generator.bb2025.Bomb.class);
        bind(SequenceGenerator.class, "CarriedPlayerScatter", com.fumbbl.ffb.server.step.generator.bb2025.CarriedPlayerScatter.class);
        bind(SequenceGenerator.class, "CatchOfTheDay", com.fumbbl.ffb.server.step.generator.bb2025.CatchOfTheDay.class);
        bind(SequenceGenerator.class, "EndGame", com.fumbbl.ffb.server.step.generator.bb2025.EndGame.class);
        bind(SequenceGenerator.class, "EndPlayerAction", com.fumbbl.ffb.server.step.generator.bb2025.EndPlayerAction.class);
        bind(SequenceGenerator.class, "EndTurn", com.fumbbl.ffb.server.step.generator.bb2025.EndTurn.class);
        bind(SequenceGenerator.class, "Foul", com.fumbbl.ffb.server.step.generator.bb2025.Foul.class);
        bind(SequenceGenerator.class, "FuriousOutburst", com.fumbbl.ffb.server.step.generator.bb2025.FuriousOutburst.class);
        bind(SequenceGenerator.class, "IllCarryYou", com.fumbbl.ffb.server.step.generator.bb2025.IllCarryYou.class);
        bind(SequenceGenerator.class, "Inducement", com.fumbbl.ffb.server.step.generator.common.Inducement.class);
        bind(SequenceGenerator.class, "Kickoff", com.fumbbl.ffb.server.step.generator.bb2025.Kickoff.class);
        bind(SequenceGenerator.class, "LookIntoMyEyes", com.fumbbl.ffb.server.step.generator.bb2025.LookIntoMyEyes.class);
        bind(SequenceGenerator.class, "Move", com.fumbbl.ffb.server.step.generator.bb2025.Move.class);
        bind(SequenceGenerator.class, "MultiBlock", com.fumbbl.ffb.server.step.generator.bb2025.MultiBlock.class);
        bind(SequenceGenerator.class, "Pass", com.fumbbl.ffb.server.step.generator.bb2025.Pass.class);
        bind(SequenceGenerator.class, "PileDriver", com.fumbbl.ffb.server.step.generator.bb2025.PileDriver.class);
        bind(SequenceGenerator.class, "Punt", com.fumbbl.ffb.server.step.generator.bb2025.Punt.class);
        bind(SequenceGenerator.class, "QuickBite", com.fumbbl.ffb.server.step.generator.bb2025.QuickBite.class);
        bind(SequenceGenerator.class, "RaidingParty", com.fumbbl.ffb.server.step.generator.bb2025.RaidingParty.class);
        bind(SequenceGenerator.class, "RiotousRookies", com.fumbbl.ffb.server.step.generator.common.RiotousRookies.class);
        bind(SequenceGenerator.class, "ScatterPlayer", com.fumbbl.ffb.server.step.generator.bb2025.ScatterPlayer.class);
        bind(SequenceGenerator.class, "Select", com.fumbbl.ffb.server.step.generator.bb2025.Select.class);
        bind(SequenceGenerator.class, "SelectBlitzTarget", com.fumbbl.ffb.server.step.generator.bb2025.SelectBlitzTarget.class);
        bind(SequenceGenerator.class, "SpecialEffect", com.fumbbl.ffb.server.step.generator.bb2025.SpecialEffect.class);
        bind(SequenceGenerator.class, "SpikedBallApo", com.fumbbl.ffb.server.step.generator.common.SpikedBallApo.class);
        bind(SequenceGenerator.class, "StartGame", com.fumbbl.ffb.server.step.generator.bb2025.StartGame.class);
        bind(SequenceGenerator.class, "ThenIStartedBlastin", com.fumbbl.ffb.server.step.generator.bb2025.ThenIStartedBlastin.class);
        bind(SequenceGenerator.class, "ThrowARock", com.fumbbl.ffb.server.step.generator.bb2025.ThrowARock.class);
        bind(SequenceGenerator.class, "ThrowKeg", com.fumbbl.ffb.server.step.generator.bb2025.ThrowKeg.class);
        bind(SequenceGenerator.class, "ThrowTeamMate", com.fumbbl.ffb.server.step.generator.bb2025.ThrowTeamMate.class);
        bind(SequenceGenerator.class, "Treacherous", com.fumbbl.ffb.server.step.generator.bb2025.Treacherous.class);
        bind(SequenceGenerator.class, "Wizard", com.fumbbl.ffb.server.step.generator.common.Wizard.class);
    }
}
