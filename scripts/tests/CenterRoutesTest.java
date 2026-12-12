import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.telegram.messenger.telepremium.aicenter.CenterRoutes;
import org.telegram.messenger.telepremium.aicenter.CenterReportRequest;

public final class CenterRoutesTest {
    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }
    public static void main(String[] args) {
        int[] primary = CenterRoutes.primary();
        int[] secondary = CenterRoutes.tools();
        check(Arrays.equals(primary, new int[]{1, 6, 2, 0}), "primary order");
        check(Arrays.equals(secondary, new int[]{4, 5, 7, 9, 8}), "every secondary tool is present");
        Set<Integer> reachable = new HashSet<>();
        for (int id : primary) check(reachable.add(id), "duplicate primary route");
        for (int id : secondary) check(reachable.add(id), "duplicate secondary route");
        check(reachable.size() == 9 && !reachable.contains(3), "authors remain inside activity");
        check(CenterRoutes.selectedTab(3) == 2, "authors select activity");
        check(CenterRoutes.normalize(-1) == 0 && CenterRoutes.normalize(42) == 9, "bound old links");
        for (int id = 0; id <= 9; id++) check(CenterRoutes.normalize(id) == id, "preserve old deep link");
        for (int id : new int[]{1,2,3,4,5,6}) check(CenterRoutes.showsScope(id), "visible scope");
        for (int id : new int[]{0,7,8,9}) check(!CenterRoutes.showsScope(id), "non analysis route");
        primary[0] = 9;
        check(CenterRoutes.primary()[0] == 1, "caller cannot mutate shared navigation");
        CenterReportRequest request = new CenterReportRequest(3, 5);
        check(request.permits(3, 5, true), "current route and epoch can present report");
        check(!request.permits(4, 5, true), "navigated report cannot replace another panel");
        check(!request.permits(3, 6, true), "privacy change drops stale report");
        check(!request.permits(3, 5, false), "lock and background deny presentation");
        request.cancelled.set(true);
        check(!request.permits(3, 5, true), "cancelled report cannot reappear");
        check(new CenterReportRequest(3, 5).permits(3, 5, true), "new job does not reuse old cancellation");
        System.out.println("CenterRoutesTest OK");
    }
}
