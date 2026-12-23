package pzbutter;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.xml.bind.JAXBContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import zombie.core.skinnedmodel.advancedanimation.AnimNode;
import zombie.util.PZXmlUtil;

/** xmlDirectUnmarshal: the peek refuses merged files, and every standalone AnimSets file gives the object the DOM path gives. */
public final class XmlDirectTest {
    public static void run() throws Exception {
        try { zombie.util.PZXmlUtil.class.getMethod("unmarshal", Class.class, java.io.InputStream.class); }
        catch (NoSuchMethodException before4223) { XmlDirect.init(); assert !XmlDirect.guard.on : "off without the game's reader"; return; }
        assert XmlDirect.standalone(bytes("<?xml version=\"1.0\"?><!-- c --><a x_extends=\"  \"/>"));
        assert !XmlDirect.standalone(bytes("<a x_extends=\"b.xml\"/>")) && !XmlDirect.standalone(bytes("<a x_include=\"b.xml\"><c/></a>"));

        File jar = new File(PZXmlUtil.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path anims = jar.toPath().getParent().resolve("media/AnimSets");
        assert Files.isDirectory(anims) : "no game media beside " + jar;
        DocumentBuilder dom = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        var marshal = JAXBContext.newInstance(AnimNode.class).createMarshaller();
        int compared = 0;
        try (var files = Files.walk(anims)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().toLowerCase().endsWith(".xml"))::iterator) {
                AnimNode mine;
                try { mine = XmlDirect.read(AnimNode.class, p.toString()); } catch (Exception e) { continue; }   // stock takes it
                if (mine == null) continue;
                Element root = dom.parse(p.toFile()).getDocumentElement();
                if (!root.getTagName().equals("animNode")) continue;
                root.normalize();
                AnimNode stock = PZXmlUtil.unmarshall(AnimNode.class, root);
                StringWriter a = new StringWriter(), b = new StringWriter();
                marshal.marshal(mine, a);
                marshal.marshal(stock, b);
                assert a.toString().equals(b.toString()) : p;
                compared++;
            }
        }
        assert compared > 100 : compared;
        System.out.println("XmlDirectTest ok (" + compared + " files)");
    }

    private static ByteArrayInputStream bytes(String s) { return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)); }
}
