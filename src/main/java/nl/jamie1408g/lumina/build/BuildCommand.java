package nl.jamie1408g.lumina.build;

import nl.jamie1408g.lumina.LuminaPlugin;
import nl.jamie1408g.lumina.build.BuildSession.Replace;
import nl.jamie1408g.lumina.build.BuildSession.Task;
import nl.jamie1408g.lumina.build.Shapes.Fill;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /build: the build menu, and everything in it as commands too (the mod's keys: undo, redo...).
 * /build [menu | mode <mode> | fill <filled|hollow|skeleton> | center | corner | replace <mode> |
 * random on|off | mirror x|y|z|here|even|odd|off | radial <slices>|here|alternate|off |
 * array <dx> <dy> <dz> <count> | array off | reach <blocks> | undo | redo | copy | paste | rotate |
 * cancel | preview on|off | dots on|off | help | paste left|right | flip | texture [on|off|pattern]]
 */
public final class BuildCommand implements TabExecutor {

    private final LuminaPlugin plugin;

    public BuildCommand(LuminaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.msg().send(sender, "general.players-only");
            return true;
        }
        if (!p.hasPermission(BuildManager.PERMISSION)) {
            plugin.msg().send(p, "general.no-permission");
            return true;
        }
        BuildManager build = plugin.build();
        BuildSession s = build.session(p);
        String sub = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.ROOT);
        String a1 = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "menu", "gui" -> {
                build.openMenu(p);
                return true;
            }
            case "help", "?" -> {
                plugin.msg().line(p, "build.help", "place", build.placeBlocks, "every", BuildManager.seconds(build.placeTicks),
                        "break", BuildManager.seconds(build.breakTicks));
                return true;
            }
            case "undo", "u" -> {
                build.undo(p);
                return true;
            }
            case "redo", "r" -> {
                build.redo(p);
                return true;
            }
            case "copy" -> {
                build.startCopy(p);
                return true;
            }
            case "paste" -> {
                switch (a1) {
                    case "left" -> build.mirrorPaste(p, true);   // a mirrored copy against the left side
                    case "right" -> build.mirrorPaste(p, false); // ... or the right side
                    default -> build.startPaste(p);
                }
                return true;
            }
            case "flip" -> {
                build.flipClipboard(p);
                return true;
            }
            case "prebuilt", "prebuilts", "building", "buildings" -> {
                if (a1.isEmpty()) {
                    build.openPrebuilts(p);
                } else {
                    build.startPrebuilt(p, a1);
                }
                return true;
            }
            case "texture", "textures" -> {
                if (a1.isEmpty()) {
                    build.openTextures(p);
                    return true;
                }
                if (a1.equals("on") || a1.equals("off")) {
                    s.textureOn = a1.equals("on");
                } else {
                    TexturePattern.Kind k = TexturePattern.Kind.parse(a1);
                    if (k == null) {
                        plugin.msg().send(p, "build.usage");
                        return true;
                    }
                    s.texturePattern = k;
                }
                s.previewKey = "";
                build.save(p, s);
                plugin.msg().actionBar(p, "build.texture-set", "state", s.textureOn ? "on" : "off",
                        "pattern", s.texturePattern.title);
                return true;
            }
            case "rotate", "turn" -> {
                build.rotateClipboard(p);
                return true;
            }
            case "cancel", "stop", "clear" -> {
                build.cancel(p);
                return true;
            }
            case "off", "disable" -> {
                build.setMode(p, BuildMode.DISABLE);
                return true;
            }
            case "mode" -> {
                BuildMode m = BuildMode.parse(a1);
                if (m == null) {
                    plugin.msg().send(p, "build.unknown-mode", "modes", modes());
                } else {
                    build.setMode(p, m);
                }
                return true;
            }
            case "fill" -> {
                try {
                    s.fill = Fill.valueOf(a1.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    plugin.msg().send(p, "build.usage");
                    return true;
                }
            }
            case "center", "centre" -> s.fromCenter = true;
            case "corner" -> s.fromCenter = false;
            case "replace" -> {
                Replace r = switch (a1) {
                    case "off", "air", "disable", "none" -> Replace.DISABLE;
                    case "all", "blocks_and_air", "both", "blocksandair" -> Replace.BLOCKS_AND_AIR;
                    case "blocks", "blocks_only", "blocksonly" -> Replace.BLOCKS_ONLY;
                    case "offhand", "offhand_only", "offhandonly" -> Replace.OFFHAND_ONLY;
                    default -> null;
                };
                if (r == null) {
                    plugin.msg().send(p, "build.usage");
                    return true;
                }
                s.replace = r;
            }
            case "random", "randomizer" -> s.randomizer = !a1.equals("off");
            case "mirror" -> {
                switch (a1) {
                    case "x" -> s.mirrorX = !s.mirrorX;
                    case "y" -> s.mirrorY = !s.mirrorY;
                    case "z" -> s.mirrorZ = !s.mirrorZ;
                    case "here", "center", "centre" -> s.mirrorCenter = BuildManager.here(p);
                    case "even" -> s.mirrorEven = true;
                    case "odd", "uneven" -> s.mirrorEven = false;
                    case "off" -> {
                        s.mirrorX = false;
                        s.mirrorY = false;
                        s.mirrorZ = false;
                    }
                    default -> {
                        plugin.msg().send(p, "build.usage");
                        return true;
                    }
                }
                if (s.mirrorCenter == null) {
                    s.mirrorCenter = BuildManager.here(p);
                }
            }
            case "radial" -> {
                switch (a1) {
                    case "here", "center", "centre" -> s.radialCenter = BuildManager.here(p);
                    case "alternate" -> s.radialAlternate = !s.radialAlternate;
                    case "off" -> s.radialOn = false;
                    case "on" -> s.radialOn = true;
                    default -> {
                        try {
                            s.radialSlices = Math.max(2, Math.min(64, Integer.parseInt(a1)));
                            s.radialOn = true;
                        } catch (NumberFormatException e) {
                            plugin.msg().send(p, "build.usage");
                            return true;
                        }
                    }
                }
                if (s.radialCenter == null) {
                    s.radialCenter = BuildManager.here(p);
                }
            }
            case "array" -> {
                if (a1.equals("off") || a1.equals("on")) {
                    s.arrayOn = a1.equals("on");
                } else {
                    try {
                        s.arrayX = clamp(Integer.parseInt(args[1]), -64, 64);
                        s.arrayY = clamp(Integer.parseInt(args[2]), -64, 64);
                        s.arrayZ = clamp(Integer.parseInt(args[3]), -64, 64);
                        s.arrayCount = clamp(Integer.parseInt(args[4]), 1, 100);
                        s.arrayOn = true;
                    } catch (RuntimeException e) {
                        plugin.msg().send(p, "build.usage");
                        return true;
                    }
                }
            }
            case "reach" -> {
                try {
                    s.reach = clamp(Integer.parseInt(a1), 5, build.reachCreative);
                } catch (NumberFormatException e) {
                    plugin.msg().send(p, "build.usage");
                    return true;
                }
            }
            case "preview" -> s.preview = !a1.equals("off");
            case "dots", "planes" -> s.showPlanes = !a1.equals("off");
            default -> {
                BuildMode m = BuildMode.parse(sub);
                if (m != null) {
                    build.setMode(p, m); // /build cube
                    return true;
                }
                plugin.msg().send(p, "build.usage");
                return true;
            }
        }
        build.save(p, s);
        plugin.msg().send(p, "build.saved", "settings", summary(s));
        return true;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    static String modes() {
        List<String> names = new ArrayList<>();
        for (BuildMode m : BuildMode.values()) {
            names.add(m.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        }
        return String.join(", ", names);
    }

    private static String summary(BuildSession s) {
        StringBuilder b = new StringBuilder(s.mode.title);
        if (s.mode.hasFill()) {
            b.append(", ").append(BuildSession.nice(s.fill).toLowerCase(Locale.ROOT));
        }
        if (s.replace != Replace.DISABLE) {
            b.append(", replace: ").append(s.replace.title.toLowerCase(Locale.ROOT));
        }
        if (s.randomizer) {
            b.append(", randomizer");
        }
        if (s.mirror().on()) {
            b.append(", mirror ").append(s.mirrorX ? "x" : "").append(s.mirrorY ? "y" : "").append(s.mirrorZ ? "z" : "");
        }
        if (s.radialOn) {
            b.append(", radial ").append(s.radialSlices);
        }
        if (s.arrayOn) {
            b.append(", array ").append(s.arrayCount).append("x (").append(s.arrayX).append(' ').append(s.arrayY).append(' ')
                    .append(s.arrayZ).append(')');
        }
        if (s.task == Task.PASTE) {
            b.append(", pasting");
        }
        return b.toString();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("menu", "mode", "fill", "center", "corner", "replace", "random", "mirror", "radial", "array",
                    "reach", "undo", "redo", "copy", "paste", "rotate", "flip", "texture", "prebuilt", "cancel", "preview", "dots", "off", "help"));
        } else if (args.length == 2) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "mode" -> {
                    for (BuildMode m : BuildMode.values()) {
                        out.add(m.name().toLowerCase(Locale.ROOT).replace('_', '-'));
                    }
                }
                case "fill" -> out.addAll(List.of("filled", "hollow", "skeleton"));
                case "replace" -> out.addAll(List.of("off", "all", "blocks", "offhand"));
                case "mirror" -> out.addAll(List.of("x", "y", "z", "here", "even", "odd", "off"));
                case "radial" -> out.addAll(List.of("4", "6", "8", "here", "alternate", "on", "off"));
                case "array" -> out.addAll(List.of("1", "0", "on", "off"));
                case "reach" -> out.addAll(List.of("8", "16", "32", "64", "128", "256", "500", "1000"));
                case "random", "randomizer", "preview", "dots" -> out.addAll(List.of("on", "off"));
                case "paste" -> out.addAll(List.of("left", "right"));
                case "prebuilt", "prebuilts" -> out.addAll(Prebuilt.keys());
                case "texture", "textures" -> out.addAll(List.of("on", "off", "random", "horizontal", "vertical", "checkerboard",
                        "gradient"));
                default -> {
                }
            }
        } else if (args.length <= 5 && args[0].equalsIgnoreCase("array")) {
            out.addAll(List.of("0", "1", "2", "3"));
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.startsWith(last));
        return out;
    }
}
