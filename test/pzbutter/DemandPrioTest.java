package pzbutter;

import java.util.concurrent.atomic.AtomicLong;

final class DemandPrioTest {
    static void run() {
        DemandPrio.resetForTest();
        bandsOrdered();
        offGuardAnswersUnchanged();
        texturePromotedAtMenu();
        bulkDemoted();
        otherBandsUntouched();
        menuStale();
        demandWindowExpires();
        DemandPrio.resetForTest();
    }

    private static void bandsOrdered() {
        assert DemandPrio.BULK < DemandPrio.TEXTURE && DemandPrio.TEXTURE < DemandPrio.MESH
            && DemandPrio.MESH < DemandPrio.DEMAND : "bands must stay strictly ordered (equal priorities never overtake)";
    }

    private static void offGuardAnswersUnchanged() {
        assert DemandPrio.reband(7) == 7 : "guard off answers stock";
        DemandPrio.guard.on = true;
        assert DemandPrio.reband(7) == 7 : "no menu, no bulk: texture band untouched";
    }

    private static void texturePromotedAtMenu() {
        assert DemandPrio.reband(7) != DemandPrio.DEMAND : "no beat yet: not demand";
        DemandPrio.menuBeat();
        assert DemandPrio.atMenu() : "fresh beat means menu";
        assert DemandPrio.reband(7) == DemandPrio.DEMAND : "texture queued at the menu is demand";
        assert DemandPrio.demandPending() : "a promotion opens the stand-down window";
    }

    private static void bulkDemoted() {
        DemandPrio.resetForTest();
        DemandPrio.guard.on = true;
        DemandPrio.bulk(true);
        assert DemandPrio.reband(7) == DemandPrio.BULK : "bulk texture work queues at the bottom";
        assert !DemandPrio.demandPending() : "a demotion is not demand";
        DemandPrio.bulk(false);
        assert DemandPrio.reband(7) == 7 : "bulk off again";
    }

    private static void otherBandsUntouched() {
        DemandPrio.menuBeat();
        DemandPrio.bulk(true);
        assert DemandPrio.reband(DemandPrio.MESH) == DemandPrio.MESH : "mesh band never rewritten";
        assert DemandPrio.reband(DemandPrio.DEMAND) == DemandPrio.DEMAND : "demand band never rewritten";
        assert DemandPrio.reband(DemandPrio.BULK) == DemandPrio.BULK : "bulk band never rewritten";
        assert DemandPrio.reband(1) == 1 : "unknown priorities pass through";
        DemandPrio.bulk(false);
    }

    private static void menuStale() {
        AtomicLong ms = new AtomicLong(1000);
        DemandPrio.clockMs = ms::get;
        DemandPrio.menuBeat();
        assert DemandPrio.atMenu() : "fresh beat";
        ms.addAndGet(2000);
        assert !DemandPrio.atMenu() : "beat older than 1000 ms is stale";
        DemandPrio.clockMs = () -> System.nanoTime() / 1_000_000L;
    }

    private static void demandWindowExpires() {
        AtomicLong ms = new AtomicLong(1000);
        DemandPrio.clockMs = ms::get;
        DemandPrio.menuBeat();
        assert DemandPrio.reband(7) == DemandPrio.DEMAND;
        assert DemandPrio.demandPending() : "just promoted";
        ms.addAndGet(DemandPrio.DEMAND_WINDOW_MS + 1);
        assert !DemandPrio.demandPending() : "stand-down window closed";
        DemandPrio.clockMs = () -> System.nanoTime() / 1_000_000L;
    }
}
