package org.telegram.messenger.telepremium.cloud;

import org.telegram.messenger.telepremium.cloud.vault.VaultVisibility;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Read-only projection. Counts and lists agree; folder unlock never makes an item global. */
public final class CloudCategoryCatalog {
    private static final String[] KEYS = {"images", "video", "audio", "apk", "archives", "documents",
            "favorites", "trash", "all"};

    private static final String[] ARCHIVES = {".zip", ".rar", ".7z", ".tar", ".gz", ".tgz", ".bz2", ".xz"};
    private static final String[] DOCUMENTS = {".pdf", ".doc", ".docx", ".xls", ".xlsx",
            ".ppt", ".pptx", ".epub", ".rtf"};

    private CloudCategoryCatalog() {}

    public static List<CloudNode> select(List<CloudNode> nodes, VaultVisibility.View visibility, String kind) {
        List<CloudNode> result = new ArrayList<>();
        int bit = 0;
        for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(kind)) bit = 1 << i;
        if (bit == 0) return result;
        boolean trash = "trash".equals(kind);
        Map<String, CloudNode> parents = trash ? index(nodes) : java.util.Collections.emptyMap();
        for (CloudNode node : nodes) {
            if (node == null || (trash ? node.state != CloudNode.STATE_TRASHED : node.state != CloudNode.STATE_ACTIVE)) continue;
            if ((kinds(node, parents) & bit) != 0 && visibility.publiclyVisible(node)) result.add(node);
        }
        return result;
    }

    public static Map<String, Integer> count(List<CloudNode> nodes, VaultVisibility.View visibility,
                                             Predicate<CloudNode> permitted) {
        Map<String, CloudNode> parents = index(nodes);
        int[] counts = new int[KEYS.length];
        for (CloudNode node : nodes) {
            int mask = kinds(node, parents);
            if (mask == 0 || !visibility.publiclyVisible(node) || !permitted.test(node)) continue;
            while (mask != 0) {
                int bit = Integer.numberOfTrailingZeros(mask);
                counts[bit]++;
                mask &= mask - 1;
            }
        }
        Map<String, Integer> result = new HashMap<>();
        for (int i = 0; i < KEYS.length; i++) result.put(KEYS[i], counts[i]);
        return result;
    }

    private static Map<String, CloudNode> index(List<CloudNode> nodes) {
        Map<String, CloudNode> out = new HashMap<>();
        // Preserve the first parent on a damaged catalog, as the previous findById did.
        for (CloudNode node : nodes) if (node != null && node.id != null) out.putIfAbsent(node.id, node);
        return out;
    }

    private static int kinds(CloudNode node, Map<String, CloudNode> parents) {
        if (node == null) return 0;
        if (node.state == CloudNode.STATE_TRASHED) {
            CloudNode parent = parents.get(node.parentId);
            return parent == null || parent.state != CloudNode.STATE_TRASHED ? 1 << 7 : 0;
        }
        if (node.state != CloudNode.STATE_ACTIVE) return 0;
        int mask = node.favorite ? 1 << 6 : 0;
        if (node.type != CloudNode.TYPE_FILE) return mask;
        mask |= 1 << 8;
        String name = node.name == null ? "" : node.name.toLowerCase();
        String mime = node.mimeType == null ? "" : node.mimeType;
        if (CloudImageNames.isImage(node)) mask |= 1;
        if (mime.startsWith("video/")) mask |= 1 << 1;
        if (mime.startsWith("audio/")) mask |= 1 << 2;
        if (name.endsWith(".apk")) mask |= 1 << 3;
        if (suffix(name, ARCHIVES)) mask |= 1 << 4;
        if (mime.startsWith("text/") || suffix(name, DOCUMENTS)) mask |= 1 << 5;
        return mask;
    }

    private static boolean suffix(String name, String... suffixes) {
        for (String suffix : suffixes) if (name.endsWith(suffix)) return true;
        return false;
    }
}
