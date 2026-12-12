package org.telegram.ui;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.telepremium.cloud.CloudNode;
import org.telegram.messenger.telepremium.cloud.vault.VaultVisibility;
import org.telegram.messenger.telepremium.cloud.vault.VaultFolderSession;
import org.telegram.messenger.telepremium.cloud.VaultFolderLocks;
import org.telegram.messenger.telepremium.cloud.TelePremiumCloudManager;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import java.util.HashSet;

public class TelePremiumCloudFolderPickerActivity extends BaseFragment {
    public interface Callback { void onFolder(String id,String name); }
    private final int account; private final String folderId; private final String title; private final Callback callback;
    private final boolean allowUnlock;
    private LinearLayout targets;
    private final VaultFolderSession.Listener lockListener =
        () -> AndroidUtilities.runOnUIThread(this::renderTargets, 1);
    public TelePremiumCloudFolderPickerActivity(int account,String folderId,String title,Callback callback){
        this(account,folderId,title,false,callback);
    }
    public TelePremiumCloudFolderPickerActivity(int account,String folderId,String title,boolean allowUnlock,Callback callback){
        this.account=account;this.folderId=folderId;this.title=title;this.allowUnlock=allowUnlock;this.callback=callback;
    }
    @Override public Theme.ResourcesProvider getResourceProvider() {
        return org.telegram.messenger.telepremium.TelePremiumShell.isPolygon()
                ? PolygonDesign.PROVIDER : super.getResourceProvider();
    }

    @Override public View createView(Context context){
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);actionBar.setTitle(title);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){@Override public void onItemClick(int id){if(id==-1)finishFragment();}});
        ScrollView s=new ScrollView(context);
        targets=new LinearLayout(context);targets.setOrientation(LinearLayout.VERTICAL);
        if (getResourceProvider() == PolygonDesign.PROVIDER) {
            s.setBackgroundColor(PolygonDesign.BASE);
            targets.setPadding(AndroidUtilities.dp(12),AndroidUtilities.dp(10),AndroidUtilities.dp(12),AndroidUtilities.dp(10));
        }
        s.addView(targets);fragmentView=s;
        VaultFolderSession.shared().addListener(lockListener);
        renderTargets();
        return fragmentView;
    }

    @Override public void onFragmentDestroy(){
        VaultFolderSession.shared().removeListener(lockListener);
        targets=null;
        super.onFragmentDestroy();
    }

    private void renderTargets(){
        if(targets==null)return;
        Context context=targets.getContext();
        targets.removeAllViews();
        TelePremiumCloudManager cloud=TelePremiumCloudManager.getInstance(account);
        addTarget(context,targets,cloud,folderId,"root".equals(folderId)?org.telegram.messenger.telepremium.TPStrings.get("TP_L10N_175", org.telegram.messenger.R.string.TP_L10N_175):title,0,false);
        addFolderTargets(context,targets,cloud,folderId,1,new HashSet<>());
    }

    private void addFolderTargets(Context context,LinearLayout list,TelePremiumCloudManager cloud,String parentId,int depth,HashSet<String> visited){
        if(!visited.add(parentId))return;
        for(CloudNode node:cloud.children(parentId,false))if(node.type==CloudNode.TYPE_FOLDER){
            VaultVisibility.View visibility=cloud.view();
            boolean locked=visibility.isClosedLock(node);
            String name=locked && VaultFolderLocks.hideLockedNames() ? "Закрытая папка" : node.name;
            addTarget(context,list,cloud,node.id,name,depth,locked);
            if(!locked) addFolderTargets(context,list,cloud,node.id,depth+1,visited);
        }
    }

    private void addTarget(Context context,LinearLayout list,TelePremiumCloudManager cloud,String id,String name,int depth,boolean locked){
        TextCell cell=new TextCell(context,getResourceProvider());
        StringBuilder prefix=new StringBuilder();for(int i=0;i<depth;i++)prefix.append("  ");
        cell.setTextAndValue(prefix+(locked?"🔒  ":depth==0?"☁  ":"📁  ")+name,org.telegram.messenger.telepremium.TPStrings.get("TP_L10N_176", org.telegram.messenger.R.string.TP_L10N_176),true);
        boolean polygon = getResourceProvider() == PolygonDesign.PROVIDER;
        if (polygon) cell.setBackground(PolygonDesign.row(PolygonDesign.SURFACE, 11));
        else cell.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        cell.setOnClickListener(v -> {
            CloudNode target=cloud.findNodeById(id);
            if(target==null || target.state!=CloudNode.STATE_ACTIVE) return;
            if(allowUnlock && cloud.view().isClosedLock(target)) {
                presentFragment(new TelePremiumFolderLockActivity(account,id,TelePremiumFolderLockActivity.MODE_UNLOCK,
                    () -> {
                        CloudNode unlocked=cloud.findNodeById(id);
                        if(unlocked==null || cloud.view().contentsHidden(id)) return;
                        callback.onFolder(id,unlocked.name);
                        finishFragment();
                    }));
                return;
            }
            callback.onFolder(id,name);
            finishFragment();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,AndroidUtilities.dp(polygon ? 54 : 60));
        if (polygon) lp.bottomMargin = AndroidUtilities.dp(5);
        list.addView(cell,lp);
    }
}

