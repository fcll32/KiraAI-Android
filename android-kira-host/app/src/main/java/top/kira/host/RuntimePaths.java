package top.kira.host;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Resolves Android readers against the same private base binding as the Linux host. */
final class RuntimePaths {
    private static final String RUNTIME = "linux-runtime";
    private static final String LEGACY = "kira-linux";
    private static final String ROOT_NAME = "rootfs-[0-9a-f]{16}";
    private static final String ROOT_LOCATION = "(" + RUNTIME + "|" + LEGACY + ")/" + ROOT_NAME;
    static File directory(Context context) { return new File(context.getFilesDir(), RUNTIME); }

    static File privateChild(File directory, String relative) {
        if (relative.isEmpty() || relative.length() > 512 || relative.indexOf('\\') >= 0 || relative.indexOf(':') >= 0) return null;
        for (String segment : relative.split("/", -1))
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) return null;
        try {
            File child = new File(directory, relative);
            if (!child.getCanonicalPath().startsWith(directory.getCanonicalPath() + File.separator)) return null;
            return child;
        } catch (IOException ignored) { return null; }
    }

    private static String verifiedIdentity(File root) {
        File marker = new File(root, ".kira-rootfs.json");
        if (!root.getName().matches(ROOT_NAME) || !Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(root.getParentFile().toPath(), LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(marker.toPath(), LinkOption.NOFOLLOW_LINKS)) return null;
        String checksum = RuntimeStatus.readJson(marker).optString("sha256");
        return checksum.matches("[0-9a-f]{64}") && root.getName().equals("rootfs-" + checksum.substring(0, 16)) ? checksum : null;
    }

    static List<File> readableRoots(Context context) {
        File files = context.getFilesDir();
        File binding = new File(directory(context), "base-binding.json");
        if (!Files.notExists(binding.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(binding.toPath(), LinkOption.NOFOLLOW_LINKS)) return Collections.emptyList();
            JSONObject current = RuntimeStatus.readJson(binding);
            String relative = current.optString("root");
            if (current.optInt("version") != 1 || !relative.matches(ROOT_LOCATION)) return Collections.emptyList();
            File root = privateChild(files, relative);
            if (root == null || !current.optString("sha256").equals(verifiedIdentity(root))) return Collections.emptyList();
            return Collections.singletonList(root);
        }
        List<File> verified = new ArrayList<>();
        for (String location : new String[]{RUNTIME, LEGACY}) {
            File parent = privateChild(files, location);
            if (parent == null || !Files.isDirectory(parent.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            File[] roots = parent.listFiles((dir, name) -> name.matches(ROOT_NAME));
            if (roots != null) for (File root : roots) if (verifiedIdentity(root) != null) verified.add(root);
        }
        return verified;
    }

    static boolean snowLumaInstalled(Context context) {
        String arch = System.getProperty("os.arch", "");
        for (File root : readableRoots(context)) if (snowLumaInstalledIn(root, arch)) return true;
        return false;
    }

    static boolean snowLumaInstalledIn(File root, String arch) {
        String platform = switch (arch) {
            case "aarch64", "arm64" -> "arm64";
            case "x86_64", "amd64" -> "x64";
            default -> null;
        };
        if (platform == null) return false;
        File program = privateChild(root, "opt/SnowLuma");
        // Only the runtime worker may move a verified copy back into place.
        if (program != null && Files.notExists(program.toPath(), LinkOption.NOFOLLOW_LINKS))
            program = privateChild(root, "opt/SnowLuma.previous");
        if (program == null || !Files.isDirectory(program.toPath(), LinkOption.NOFOLLOW_LINKS)
                || !bridgeLink(program, "config") || !bridgeLink(program, "logs")) return false;
        File marker = privateChild(program, ".kira-snowluma.json");
        if (marker == null || !Files.isRegularFile(marker.toPath(), LinkOption.NOFOLLOW_LINKS)
                || marker.length() > 1024) return false;
        JSONObject installed = RuntimeStatus.readJson(marker);
        return installed.length() == 2 && "v2.4.3".equals(installed.optString("version"))
            && "3.2.36-55123".equals(installed.optString("qq_version"))
            && present(program, "index.mjs") && present(program, "check-node-version.cjs")
            && present(program, "client/index.html")
            && present(program, "native/snowluma-linux-" + platform + ".node")
            && present(program, "native/snowluma-linux-" + platform + ".so")
            && present(program, "native/websocket-linux-" + platform + ".node")
            && present(root, "opt/QQ/qq") && present(root, "usr/share/novnc/vnc.html");
    }

    private static boolean bridgeLink(File program, String name) {
        // The guest-absolute target is resolved inside PRoot, never by Android.
        try {
            return ("/run/kira-host/snowluma/" + name).equals(
                Files.readSymbolicLink(new File(program, name).toPath()).toString());
        } catch (IOException error) { return false; }
    }

    private static boolean present(File root, String relative) {
        File file = privateChild(root, relative);
        if (file == null) return false;
        return Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() > 0;
    }
}
