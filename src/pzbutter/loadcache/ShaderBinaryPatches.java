package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** The GL entry points shaderBinaryCache watches (LWJGL's GL20, as the game's ShaderUnit and ShaderProgram call them). */
@On(Threads.Kind.ANY)
public final class ShaderBinaryPatches {
    private ShaderBinaryPatches() {}

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glShaderSource", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class Source {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int shader, @Patch.Argument(1) CharSequence text) { ShaderBinaryCache.onShaderSource(shader, text); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glCompileShader", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class Compile {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int shader) { return ShaderBinaryCache.onCompile(shader); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glGetShaderi", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class Status {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int shader, @Patch.Argument(1) int pname, @Patch.Return(readOnly = false) int ret) {
            ret = ShaderBinaryCache.onShaderi(shader, pname, ret);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glAttachShader", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class Attach {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int program, @Patch.Argument(1) int shader) { ShaderBinaryCache.onAttach(program, shader); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glBindAttribLocation", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class Bind {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int program, @Patch.Argument(1) int index, @Patch.Argument(2) CharSequence name) { ShaderBinaryCache.onBind(program, index, name); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glLinkProgram", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class Link {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int program) { return ShaderBinaryCache.onLink(program); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int program) { ShaderBinaryCache.onLinked(program); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glDeleteShader", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class DeleteShader {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int shader) { ShaderBinaryCache.onDeleteShader(shader); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glDeleteProgram", strictMatch = true)
    @Uses({"shaderBinaryCache"})
    public static class DeleteProgram {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int program) { ShaderBinaryCache.onDeleteProgram(program); }
    }
}
