package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/** A mod jar that repeats a -javaagent jar's classes stays off the woven launch's class path. */
final class AgentShadowTest {
    static void run() throws Exception {
        Path dir = Files.createTempDirectory("agentshadow");
        Path agent = jar(dir.resolve("agent.jar"), "x/vm/Fast.class"), same = jar(dir.resolve("mod.jar"), "x/vm/Fast.class"),
            other = jar(dir.resolve("other.jar"), "y/Other.class");
        var agents = ModJars.agentJars(List.of("-Xmx1g", "-javaagent:" + agent + "=opt", "-javaagent:" + dir.resolve("missing.jar")));
        assert agents.equals(List.of(agent, dir.resolve("missing.jar"))) : agents;
        assert ModJars.sharesClass(same, agents);
        // C-555: the guard jar holds copies of our own classes; counted as an agent it took PZButter.jar off the class path from the second start on, and the JVM refused the start cache
        assert ModJars.agentJars(List.of("-javaagent:pzbutter-guard.jar=/mods/PZButter|/cache", "-javaagent:" + agent)).equals(List.of(agent));
        assert !ModJars.sharesClass(other, agents);
        assert !ModJars.sharesClass(dir.resolve("gone.jar"), agents) : "unreadable: left as recorded";
    }

    private static Path jar(Path to, String name) throws Exception {
        try (var out = new JarOutputStream(Files.newOutputStream(to))) {
            out.putNextEntry(new JarEntry(name));
            out.closeEntry();
        }
        return to;
    }
}
