import org.telegram.messenger.telepremium.cloud.CloudBatchMove;
import org.telegram.messenger.telepremium.cloud.CloudNode;
import org.telegram.messenger.telepremium.cloud.vault.VaultFolderSession;
import org.telegram.messenger.telepremium.cloud.vault.VaultVisibility;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class CloudBatchMoveTest {
    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }
    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid move accepted");
    }
    public static void main(String[] args) {
        String rootId = "root";
        CloudNode root = CloudNode.folder(null, "Cloud"); root.id = rootId;
        CloudNode publicDir = CloudNode.folder(rootId, "Public");
        CloudNode vault = CloudNode.folder(rootId, "Private"); vault.lock = "FL1";
        CloudNode nested = CloudNode.folder(vault.id, "Nested");
        CloudNode photo = CloudNode.file(rootId, "one.jpg", "image/jpeg", 2, null);
        CloudNode song = CloudNode.file(rootId, "two.ogg", "audio/ogg", 3, null);
        CloudNode app = CloudNode.file(rootId, "three.apk", "application/octet-stream", 4, null);
        CloudNode privatePhoto = CloudNode.file(nested.id, "private.jpg", "image/jpeg", 5, null);
        CloudNode keyed = CloudNode.file(rootId, "old.apk", "application/octet-stream", 6, null);
        keyed.keyRef = vault.id;
        CloudNode trashed = CloudNode.file(rootId, "trash.apk", "application/octet-stream", 7, null);
        trashed.state = CloudNode.STATE_TRASHED;
        List<CloudNode> nodes = new ArrayList<>(List.of(root,publicDir,vault,nested,photo,song,app,privatePhoto,keyed,trashed));
        VaultFolderSession session = new VaultFolderSession(() -> 0L);
        VaultVisibility.View closed = new VaultVisibility.View(nodes,session);
        Map<String,String> files = Map.of(photo.id,rootId,song.id,rootId,app.id,rootId);
        check(CloudBatchMove.plan(nodes,files,publicDir.id,closed).size()==3,"all three file types");
        Map<String,String> single = Map.of(photo.id, rootId);
        check(CloudBatchMove.plan(nodes,single,publicDir.id,closed).equals(List.of(photo)), "single selection uses atomic planner");
        rejects(() -> CloudBatchMove.plan(nodes,single,nested.id,closed));
        photo.parentId = publicDir.id; // Concurrent update before the picker accepts a destination.
        rejects(() -> CloudBatchMove.plan(nodes,single,nested.id,closed));
        rejects(() -> CloudBatchMove.plan(nodes,single,rootId,closed));
        photo.parentId = rootId;
        check(CloudBatchMove.plan(nodes,files,rootId,closed).isEmpty(),"already at target");
        check(photo.parentId.equals(rootId)&&song.parentId.equals(rootId)&&app.parentId.equals(rootId),"planner never changes live nodes");
        rejects(() -> CloudBatchMove.plan(nodes,files,nested.id,closed));
        rejects(() -> CloudBatchMove.plan(nodes,Map.of(photo.id,rootId,privatePhoto.id,nested.id),publicDir.id,closed));
        rejects(() -> CloudBatchMove.plan(nodes,Map.of(photo.id,publicDir.id),publicDir.id,closed));
        rejects(() -> CloudBatchMove.plan(nodes,Map.of(trashed.id,rootId),publicDir.id,closed));
        rejects(() -> CloudBatchMove.plan(nodes,Map.of("missing",rootId),publicDir.id,closed));
        rejects(() -> CloudBatchMove.plan(nodes,Map.of(vault.id,rootId),publicDir.id,closed));
        check(!closed.visible(privatePhoto),"closed folder cannot disclose its children");
        check(closed.filterPublic(List.of(photo,privatePhoto,keyed)).equals(List.of(photo)),"closed global list");
        session.put(vault.id, new byte[32], 60_000);
        VaultVisibility.View open = new VaultVisibility.View(nodes,session);
        check(open.visible(privatePhoto),"opened folder shows its file locally");
        check(open.filterPublic(List.of(photo,privatePhoto,keyed)).equals(List.of(photo)),"open global list and count exclude private content");
        check(CloudBatchMove.plan(nodes,files,nested.id,open).size()==3,"unlocked nested destination");
        check(CloudBatchMove.plan(nodes,Map.of(privatePhoto.id,nested.id),publicDir.id,open).size()==1,"explicit move out");
        System.out.println("CloudBatchMoveTest OK");
    }
}
