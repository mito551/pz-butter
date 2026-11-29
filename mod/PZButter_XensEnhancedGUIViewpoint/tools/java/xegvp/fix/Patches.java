package xegvp.fix;

import me.zed_0xff.zombie_buddy.Patch;

/** XEGLook finds Viewpoint's members through its own method(owner, name, types): only the owner is redirected. */
public final class Patches {
    private Patches() {}

    @Patch(className = "xeg.camera.XEGLook", methodName = "method")
    public static class Lookup {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(value = 0, readOnly = false) Class<?> owner, @Patch.Argument(1) String name) {
            owner = Moved.owner(owner, name);
        }
    }
}
