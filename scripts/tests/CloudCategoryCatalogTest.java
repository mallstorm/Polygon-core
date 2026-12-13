import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.telegram.messenger.telepremium.cloud.CloudCategoryCatalog;
import org.telegram.messenger.telepremium.cloud.CloudNode;
import org.telegram.messenger.telepremium.cloud.vault.VaultFolderSession;
import org.telegram.messenger.telepremium.cloud.vault.VaultVisibility;

public final class CloudCategoryCatalogTest {
    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }
    public static void main(String[] args) {
        CloudNode root = CloudNode.folder(null, "Cloud"); root.id = "root";
        CloudNode jpg = CloudNode.file(root.id, "one.JPG", "application/octet-stream", 1, null);
        jpg.favorite = true;
        CloudNode mp4 = CloudNode.file(root.id, "video.mp4", "video/mp4", 2, null);
        CloudNode rar = CloudNode.file(root.id, "pack.xz", "application/octet-stream", 3, null);
        CloudNode pdf = CloudNode.file(root.id, "doc.pdf", "application/pdf", 4, null);
        CloudNode apk = CloudNode.file(root.id, "app.apk", "application/octet-stream", 5, null);
        CloudNode locked = CloudNode.folder(root.id, "Locked"); locked.lock = "FL1";
        CloudNode hidden = CloudNode.file(locked.id, "private.jpg", "image/jpeg", 6, null);
        CloudNode keyed = CloudNode.file(root.id, "pending.apk", "application/octet-stream", 7, null);
        keyed.keyRef = locked.id;
        CloudNode trashed = CloudNode.folder(root.id, "Trash"); trashed.state = CloudNode.STATE_TRASHED;
        CloudNode nestedTrash = CloudNode.file(trashed.id, "nested.pdf", "application/pdf", 8, null);
        nestedTrash.state = CloudNode.STATE_TRASHED;
        CloudNode orphan = CloudNode.file("missing", "orphan.jpg", "image/jpeg", 9, null);
        List<CloudNode> nodes = new ArrayList<>(List.of(root,jpg,mp4,rar,pdf,apk,locked,hidden,keyed,trashed,nestedTrash,orphan));
        VaultFolderSession session = new VaultFolderSession(() -> 0L);
        VaultVisibility.View view = new VaultVisibility.View(nodes,session);
        Map<String,Integer> counts = CloudCategoryCatalog.count(nodes, view, n -> true);
        check(counts.get("all") == 5 && counts.get("audio") == 0 && counts.get("images") == 1, "public types");
        check(counts.get("favorites") == 1 && counts.get("trash") == 1, "favorites and root trash");
        counts.forEach((kind,count) ->
                check(CloudCategoryCatalog.select(nodes, view, kind).size() == count, "count/list parity: " + kind));
        check(CloudCategoryCatalog.count(nodes, view, n -> n != jpg).get("images") == 0,
                "UI category protection can only further restrict a count");
        session.put(locked.id, new byte[32], 60_000);
        check(CloudCategoryCatalog.count(nodes, new VaultVisibility.View(nodes,session), n -> true).equals(counts),
                "unlocking a folder must not broaden global results or counts");
        check(CloudCategoryCatalog.select(nodes, view, "unknown").isEmpty(), "unknown categories");
        System.out.println("CloudCategoryCatalogTest OK");
    }
}
