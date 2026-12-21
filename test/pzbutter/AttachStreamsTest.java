package pzbutter;

import java.util.Arrays;
import java.util.Objects;
import java.util.Random;

/** worldGenAttachFast: oracle (both helpers equal the stream chains) and probe (the class rewrites, verifies, only once). */
public final class AttachStreamsTest {
    static void run() throws Exception {
        Random r = new Random(5);
        String[] values = {null, "Grass", "Sand", "Dirt", new String("Grass")};
        for (int n = 0; n < 2000; n++) {
            var in = new java.util.ArrayList<String>();
            for (int i = r.nextInt(9); i > 0; i--) in.add(values[r.nextInt(values.length)]);
            assert AttachStreams.distinct(in).equals(in.stream().distinct().toList()) : in;
            assert AttachStreams.distinctNonNull(in).equals(in.stream().distinct().filter(Objects::nonNull).toList()) : in;
            assert AttachStreams.distinct(Arrays.asList(in.toArray())).equals(in.stream().distinct().toList()) : in;
        }
        byte[] bytes;
        try (var st = ClassLoader.getSystemResourceAsStream(AttachStreams.CLS + ".class")) { bytes = st.readAllBytes(); }
        byte[] out = AttachStreams.rewrite(bytes, ClassLoader.getSystemClassLoader());
        assert out != null;
        assert java.lang.classfile.ClassFile.of().verify(out).isEmpty();
        assert AttachStreams.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("AttachStreamsTest ok");
    }
}
