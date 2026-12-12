package org.telegram.messenger.telepremium.cloud;

import org.telegram.messenger.telepremium.cloud.vault.VaultVisibility;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Plans an all-or-nothing catalog move. The live snapshot is never edited by the plan. */
public final class CloudBatchMove {
    private CloudBatchMove() {}

    public static List<CloudNode> plan(List<CloudNode> nodes, Map<String, String> expectedParents,
                                      String target, VaultVisibility.View visibility) {
        if (expectedParents.isEmpty()) throw new IllegalArgumentException("Выберите файлы");
        Map<String, CloudNode> byId = new HashMap<>();
        for (CloudNode node : nodes) byId.put(node.id, node);
        if (!activeFolderPath(byId, target) || visibility.contentsHidden(target))
            throw new IllegalArgumentException("Папка назначения недоступна. Закрытую папку сначала откройте.");
        List<CloudNode> changed = new ArrayList<>();
        for (Map.Entry<String, String> entry : expectedParents.entrySet()) {
            CloudNode node = byId.get(entry.getKey());
            if (node == null || node.type != CloudNode.TYPE_FILE || node.state != CloudNode.STATE_ACTIVE
                    || !Objects.equals(node.parentId, entry.getValue())
                    || !activeFolderPath(byId, node.parentId) || !visibility.visible(node)) {
                throw new IllegalArgumentException("Один из выбранных файлов больше недоступен. Обновите список.");
            }
            if (!Objects.equals(target, node.parentId)) changed.add(node);
        }
        return changed;
    }

    private static boolean activeFolderPath(Map<String, CloudNode> byId, String id) {
        Set<String> seen = new HashSet<>();
        while (id != null && seen.add(id)) {
            CloudNode node = byId.get(id);
            if (node == null || node.type != CloudNode.TYPE_FOLDER || node.state != CloudNode.STATE_ACTIVE)
                return false;
            if ("root".equals(id)) return node.parentId == null;
            id = node.parentId;
        }
        return false;
    }
}
