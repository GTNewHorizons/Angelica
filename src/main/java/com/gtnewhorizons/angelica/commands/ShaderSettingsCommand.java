package com.gtnewhorizons.angelica.commands;

import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.screenshot.ShaderSettingsScreenshots;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.option.MergedStringOption;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.Profile;
import net.coderbot.iris.shaderpack.option.values.OptionValues;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

public final class ShaderSettingsCommand {
    private static final String[] SUBCOMMANDS = {"set", "get", "reset", "profile", "import", "pack", "debug", "cache", "screenshots", "reload", "error", "uniform"};
    private static final String USAGE = "/angelica shaders <" + String.join("|", SUBCOMMANDS) + ">";
    private static final String OFF = "off";
    private static final List<String> BOOLEAN_VALUES = List.of("true", "false");

    private ShaderSettingsCommand() {
    }

    public static void process(ICommandSender sender, String[] args) {
        if (args.length == 0) {
            reply(sender, "Usage: " + USAGE);
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "set" -> set(sender, args);
            case "get" -> get(sender, args);
            case "reset" -> reset(sender, args);
            case "profile" -> profile(sender, args);
            case "import" -> importSettings(sender, args);
            case "pack" -> pack(sender, args);
            case "debug" -> debug(sender, args);
            case "cache" -> cache(sender, args);
            case "screenshots" -> screenshots(sender, args);
            case "reload" -> reload(sender);
            case "error" -> showError(sender);
            case "uniform" -> uniform(sender, args);
            default -> reply(sender, "Usage: " + USAGE);
        }
    }

    public static List<String> complete(String[] args) {
        if (args.length == 1) {
            return CommandBase.getListOfStringsMatchingLastWord(args, SUBCOMMANDS);
        }
        final String subcommand = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (subcommand) {
                case "set", "get", "reset" -> CommandBase.getListOfStringsFromIterableMatchingLastWord(args, optionNames());
                case "profile" -> CommandBase.getListOfStringsFromIterableMatchingLastWord(args, Iris.getCurrentPack().map(pack -> profiles(pack).keySet()).orElse(Set.of()));
                case "pack" -> CommandBase.getListOfStringsFromIterableMatchingLastWord(args, packNamesAndOff());
                case "debug", "cache", "screenshots" -> CommandBase.getListOfStringsMatchingLastWord(args, "on", OFF);
                default -> new ArrayList<>();
            };
        }
        if ("uniform".equals(subcommand)) {
            final CustomUniforms uniforms = UniformReadout.current();
            final Set<String> names = uniforms == null ? new TreeSet<>() : new TreeSet<>(uniforms.names());
            if (args.length == 2) names.add("watch");
            return CommandBase.getListOfStringsFromIterableMatchingLastWord(args, names);
        }
        if (args.length == 3 && "set".equals(subcommand)) {
            final List<String> allowed = Iris.getCurrentPack().flatMap(pack -> allowedValues(optionSet(pack), args[1])).orElse(List.of());
            return CommandBase.getListOfStringsFromIterableMatchingLastWord(args, allowed);
        }
        return new ArrayList<>();
    }

    private static void set(ICommandSender sender, String[] args) {
        if (args.length != 3) {
            reply(sender, "Usage: /angelica shaders set <option> <value>");
            return;
        }
        final ShaderPack pack = requirePack(sender);
        if (pack == null) return;
        final String name = args[1];
        final String value = args[2];
        final Optional<List<String>> allowed = allowedValues(optionSet(pack), name);
        if (allowed.isEmpty()) {
            error(sender, "Unknown option " + name);
            return;
        }
        if (!allowed.get().contains(value)) {
            error(sender, "Invalid value " + value + " for " + name + ", allowed: " + String.join(", ", allowed.get()));
            return;
        }
        setOption(sender, name, value);
    }

    private static void get(ICommandSender sender, String[] args) {
        if (args.length != 2) {
            reply(sender, "Usage: /angelica shaders get <option>");
            return;
        }
        final ShaderPack pack = requirePack(sender);
        if (pack == null) return;
        final String name = args[1];
        final OptionSet options = optionSet(pack);
        if (allowedValues(options, name).isEmpty()) {
            error(sender, "Unknown option " + name);
            return;
        }
        final OptionValues values = pack.getShaderPackOptions().getOptionValues();
        final String current = options.isBooleanOption(name) ? Boolean.toString(values.getBooleanValueOrDefault(name)) : values.getStringValueOrDefault(name);
        final String pending = Iris.getShaderPackOptionQueue().get(name);
        reply(sender, name + " = " + current + (pending != null && !pending.equals(current) ? " (pending " + pending + ")" : ""));
    }

    private static void reset(ICommandSender sender, String[] args) {
        if (args.length > 2) {
            reply(sender, "Usage: /angelica shaders reset [option]");
            return;
        }
        final ShaderPack pack = requirePack(sender);
        if (pack == null) return;
        if (args.length == 1) {
            Iris.resetShaderPackOptionsOnNextReload();
            applyAndReport(sender, "All options reset to their defaults (reloaded)");
            return;
        }
        final String name = args[1];
        final OptionSet options = optionSet(pack);
        if (options.isBooleanOption(name)) {
            setOption(sender, name, Boolean.toString(options.getBooleanOptions().get(name).getOption().getDefaultValue()));
        } else if (options.getStringOptions().containsKey(name)) {
            setOption(sender, name, options.getStringOptions().get(name).getOption().getDefaultValue());
        } else {
            error(sender, "Unknown option " + name);
        }
    }

    private static void profile(ICommandSender sender, String[] args) {
        if (args.length != 2) {
            reply(sender, "Usage: /angelica shaders profile <name>");
            return;
        }
        final ShaderPack pack = requirePack(sender);
        if (pack == null) return;
        final Map<String, Profile> profiles = profiles(pack);
        final Profile profile = profiles.get(args[1]);
        if (profile == null) {
            final Set<String> names = profiles.keySet();
            error(sender, "Unknown profile " + args[1] + (names.isEmpty() ? ", this pack has no profiles" : ", expected one of: " + String.join(", ", names)));
            return;
        }
        Iris.queueShaderPackOptionsFromProfile(profile);
        applyAndReport(sender, "Profile " + args[1] + " applied (reloaded)");
    }

    private static void importSettings(ICommandSender sender, String[] args) {
        if (args.length < 2) {
            reply(sender, "Usage: /angelica shaders import <file>");
            return;
        }
        final ShaderPack pack = requirePack(sender);
        if (pack == null) return;
        final String fileArg = joinFrom(args, 1);
        Path file;
        try {
            file = Paths.get(fileArg);
        } catch (InvalidPathException e) {
            error(sender, "Not a valid path: " + fileArg);
            return;
        }
        if (!file.isAbsolute()) {
            file = Minecraft.getMinecraft().mcDataDir.toPath().resolve(file);
        }
        if (!Files.isRegularFile(file)) {
            error(sender, "No such file: " + file);
            return;
        }
        final String fileName = file.getFileName().toString();
        final Properties props = ShaderSettingsScreenshots.readImport(file, ShaderSettingsScreenshots.decodeEmbedded(file), optionSet(pack));
        if (props == null) {
            errorKey(sender, ShaderSettingsScreenshots.FAILED_IMPORT_KEY, fileName);
            return;
        }
        Iris.queueShaderPackOptionsFromProperties(props);
        applyAndReport(sender, "Imported settings from " + fileName + " (reloaded)");
    }

    private static void pack(ICommandSender sender, String[] args) {
        if (args.length < 2) {
            reply(sender, "Usage: /angelica shaders pack <name|off>");
            return;
        }
        final String name = joinFrom(args, 1);
        if (OFF.equals(name)) {
            final boolean reloaded = Iris.applySelection(Iris.getIrisConfig().getShaderPackName().orElse(null), false);
            reply(sender, reloaded ? "Shaders off" : "Shaders are already off");
            return;
        }
        final Collection<String> packs;
        try {
            packs = Iris.getShaderpacksDirectoryManager().enumerate();
        } catch (IOException e) {
            Iris.logger.error("Failed to list the shader packs", e);
            error(sender, "Could not list the shader packs; see the log");
            return;
        }
        if (!packs.contains(name)) {
            error(sender, "Unknown shader pack " + name + (packs.isEmpty() ? ", the shaderpacks folder is empty" : ", expected one of: " + String.join(", ", packs)));
            return;
        }
        if (!name.equals(Iris.getCurrentPackName())) {
            Iris.clearShaderPackOptionQueue();
        }
        final boolean reloaded = Iris.applySelection(name, true);
        if (!reloaded && Iris.isFallback()) {
            reload(sender);
            return;
        }
        reportLoaded(sender, "Shader pack " + name + (reloaded ? " (reloaded)" : " is already active"));
    }

    private static void debug(ICommandSender sender, String[] args) {
        final Boolean on = parseOnOff(sender, args, "debug");
        if (on == null) return;
        Iris.setDebug(on);
        reportLoaded(sender, "Shader debug mode " + onOff(on) + " (reloaded)");
    }

    private static void cache(ICommandSender sender, String[] args) {
        final Boolean on = parseOnOff(sender, args, "cache");
        if (on == null) return;
        if (Iris.setSaveCompiledShaders(on)) {
            reportLoaded(sender, "Save compiled shaders " + onOff(on) + " (reloaded)");
        } else {
            reply(sender, "Save compiled shaders " + onOff(on));
        }
    }

    private static void screenshots(ICommandSender sender, String[] args) {
        final Boolean on = parseOnOff(sender, args, "screenshots");
        if (on == null) return;
        try {
            Iris.getIrisConfig().setShaderSettingsInScreenshots(on);
        } catch (IOException e) {
            Iris.logger.error("Failed to save the Iris config", e);
            error(sender, "Could not save the Iris config; see the log");
            return;
        }
        reply(sender, "Shader settings in screenshots " + onOff(on));
    }

    private static void reload(ICommandSender sender) {
        try {
            Iris.reload();
        } catch (IOException e) {
            Iris.logger.error("Failed to reload shaders", e);
            error(sender, "Shader reload failed; see the log");
            return;
        }
        reportLoaded(sender, "Shaders reloaded");
    }

    private static void showError(ICommandSender sender) {
        if (!ShaderLoadFailure.requestScreen()) reply(sender, "No shader pack has failed to load");
    }

    private static void setOption(ICommandSender sender, String name, String value) {
        if (Iris.setShaderPackOption(name, value)) {
            reply(sender, name + " = " + value + " (live)");
            return;
        }
        applyAndReport(sender, name + " = " + value + " (reloaded)");
    }

    private static void applyAndReport(ICommandSender sender, String message) {
        Iris.applySelection(Iris.getCurrentPackName(), true);
        reportLoaded(sender, message);
    }

    private static void reportLoaded(ICommandSender sender, String message) {
        if (!Iris.isFallback()) reply(sender, message);
    }

    private static void uniform(ICommandSender sender, String[] args) {
        final boolean watch = args.length >= 2 && "watch".equals(args[1]);
        if (watch && args.length == 3 && OFF.equals(args[2])) {
            UniformReadout.watch(null);
            reply(sender, "Stopped watching uniforms");
            return;
        }
        final int first = watch ? 2 : 1;
        if (args.length <= first) {
            reply(sender, "Usage: /angelica shaders uniform [watch] <name>... | uniform watch off");
            return;
        }
        final CustomUniforms uniforms = UniformReadout.current();
        if (uniforms == null) {
            error(sender, "No shader pack is running");
            return;
        }
        final List<String> names = List.of(Arrays.copyOfRange(args, first, args.length));
        if (watch) {
            UniformReadout.watch(names);
            reply(sender, "Watching " + String.join(", ", names) + "; stop with /angelica shaders uniform watch off");
            return;
        }
        for (String name : names) {
            final String line = UniformReadout.describe(name, uniforms.valueOf(name));
            Iris.logger.info("Uniform: {}", line);
            reply(sender, line);
        }
    }

    @Nullable
    private static ShaderPack requirePack(ICommandSender sender) {
        final Optional<ShaderPack> pack = Iris.getCurrentPack();
        if (pack.isEmpty()) {
            error(sender, "No shader pack is loaded; select one with /angelica shaders pack <name>");
        }
        return pack.orElse(null);
    }

    private static OptionSet optionSet(ShaderPack pack) {
        return pack.getShaderPackOptions().getOptionSet();
    }

    private static Set<String> optionNames() {
        final Set<String> names = new TreeSet<>();
        Iris.getCurrentPack().ifPresent(pack -> {
            names.addAll(optionSet(pack).getStringOptions().keySet());
            names.addAll(optionSet(pack).getBooleanOptions().keySet());
        });
        return names;
    }

    private static Optional<List<String>> allowedValues(OptionSet options, String name) {
        final MergedStringOption string = options.getStringOptions().get(name);
        if (string != null) {
            return Optional.of(string.getOption().getAllowedValues());
        }
        return options.isBooleanOption(name) ? Optional.of(BOOLEAN_VALUES) : Optional.empty();
    }

    private static Map<String, Profile> profiles(ShaderPack pack) {
        final Map<String, Profile> profiles = new LinkedHashMap<>();
        pack.getMenuContainer().getProfiles().forEach(profiles::putIfAbsent);
        pack.getMenuContainer().getProfiles2().forEach(profiles::putIfAbsent);
        return profiles;
    }

    private static List<String> packNamesAndOff() {
        final List<String> names = new ArrayList<>();
        try {
            names.addAll(Iris.getShaderpacksDirectoryManager().enumerate());
        } catch (IOException e) {
            Iris.logger.warn("Failed to list the shader packs for tab completion", e);
        }
        names.add(OFF);
        return names;
    }

    @Nullable
    private static Boolean parseOnOff(ICommandSender sender, String[] args, String subcommand) {
        if (args.length == 2) {
            final String value = args[1].toLowerCase(Locale.ROOT);
            if ("on".equals(value)) return Boolean.TRUE;
            if (OFF.equals(value)) return Boolean.FALSE;
        }
        reply(sender, "Usage: /angelica shaders " + subcommand + " <on|off>");
        return null;
    }

    private static String onOff(boolean on) {
        return on ? "on" : OFF;
    }

    private static String joinFrom(String[] args, int start) {
        return String.join(" ", Arrays.copyOfRange(args, start, args.length));
    }

    private static void reply(ICommandSender sender, String message) {
        sender.addChatMessage(new ChatComponentText(EnumChatFormatting.AQUA + "[Angelica] " + EnumChatFormatting.WHITE + message));
    }

    private static void error(ICommandSender sender, String message) {
        sender.addChatMessage(new ChatComponentText(EnumChatFormatting.RED + "[Angelica] " + message));
    }

    private static void errorKey(ICommandSender sender, String key, Object... args) {
        final ChatComponentText message = new ChatComponentText("[Angelica] ");
        message.getChatStyle().setColor(EnumChatFormatting.RED);
        message.appendSibling(new ChatComponentTranslation(key, args));
        sender.addChatMessage(message);
    }
}
