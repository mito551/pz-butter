package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashMap;
import zombie.characters.component.FrameKeeperComponent;
import zombie.characters.component.StateMachineComponent;
import zombie.characters.ecs.ECSComponent;
import zombie.characters.ecs.ECSEntity;

/** ecsLookupFast's call sites: every scanned class rewrites and verifies, and a bound site answers as the game's lookup does. */
final class EcsSitesTest {
    static void run() throws Exception {
        sitesRewrite();
        try { boundSiteIsStock(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    private static void sitesRewrite() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        int sites = 0;
        for (String c : EcsFast.SITE_CLASSES) {
            byte[] out = EcsFast.rewrite(FastTest.bytes(c + ".class"), l);
            check(out != null, c + " has a site");
            String bad = FastTransform.verifyError(out, l);
            check(bad == null, c + " verifies: " + bad);
            for (var m : ClassFile.of().parse(out).methods())
                if (m.code().isPresent())
                    for (var e : m.code().get()) if (e instanceof InvokeDynamicInstruction i && i.bootstrapMethod().owner().displayName().equals("EcsFast")) sites++;
            check(EcsFast.rewrite(out, l) == null, c + " twice");
        }
        check(sites >= 20, "sites: " + sites);
        check(EcsFast.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "a class without a site");
        String entity = "zombie/characters/ecs/ECSEntity";
        check(new String(EcsFast.rewrite(FastTest.bytes(entity + ".class"), l), java.nio.charset.StandardCharsets.ISO_8859_1).contains("castOrNull"), "the cast call");
    }

    private static void boundSiteIsStock() throws Throwable {
        HashMap<Class<? extends ECSComponent>, ECSComponent> map = new HashMap<>();
        ECSEntity e = new ECSEntity() {
            @Override public HashMap<Class<? extends ECSComponent>, ECSComponent> getECSComponentMap() { return map; }
        };
        MethodType type = MethodType.methodType(ECSComponent.class, ECSEntity.class);
        var tryGet = EcsFast.bootstrap(MethodHandles.lookup(), "tryGetECSComponent", type, FrameKeeperComponent.class).dynamicInvoker();
        var get = EcsFast.bootstrap(MethodHandles.lookup(), "getECSComponent", type, FrameKeeperComponent.class).dynamicInvoker();
        check((ECSComponent) tryGet.invokeExact(e) == null && e.tryGetECSComponent(FrameKeeperComponent.class) == null, "missing: null");
        String stock = failure(() -> e.getECSComponent(FrameKeeperComponent.class));
        check(stock != null && stock.equals(failure(() -> {
            try { var ignored = (ECSComponent) get.invokeExact(e); } catch (RuntimeException x) { throw x; } catch (Throwable t) { throw new AssertionError(t); }
        })), "missing: the game's exception");
        e.setECSComponent(new FrameKeeperComponent());
        ECSComponent want = e.tryGetECSComponent(FrameKeeperComponent.class);
        check(want != null && (ECSComponent) tryGet.invokeExact(e) == want && (ECSComponent) get.invokeExact(e) == want, "present");
        var sm = EcsFast.bootstrap(MethodHandles.lookup(), "tryGetECSComponent", type, StateMachineComponent.class).dynamicInvoker();
        check((ECSComponent) sm.invokeExact(e) == null, "state machine on a non-character");
        check(EcsFast.castOrNull("a", String.class).equals("a") && EcsFast.castOrNull("a", Integer.class) == null && EcsFast.castOrNull(null, String.class) == null, "cast");
    }

    private static String failure(Runnable r) {
        try { r.run(); return null; } catch (RuntimeException x) { return x.getClass() + " " + x.getMessage(); }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("EcsSitesTest: " + what); }
}
