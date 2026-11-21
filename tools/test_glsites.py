import unittest

import glsites

JAVAP = """\
Compiled from "A.java"
public class zombie.A {
  public void f();
    Code:
       0: invokestatic  #1                  // Method org/lwjgl/opengl/GL11.glBindTexture:(II)V
       3: invokestatic  #1                  // Method org/lwjgl/opengl/GL11.glBindTexture:(II)V
       6: invokestatic  #2                  // Method org/lwjgl/glfw/GLFW.glfwPollEvents:()V
}
Compiled from "B.java"
public class zombie.B {
  public void g();
    Code:
       0: invokestatic  #1                  // Method org/lwjgl/opengl/GL11.glBindTexture:(II)V
       3: invokestatic  #3                  // Method org/lwjgl/opengl/GL15.glBufferData:(ILjava/nio/ByteBuffer;I)V
       6: invokestatic  #4                  // Method org/lwjgl/opengl/GL15.glBufferData:(IJI)V
}
"""


class GlSitesTest(unittest.TestCase):
    def rows(self):
        return {(r[0], r[1], r[2]): r for r in glsites.rows(glsites.scan(JAVAP))}

    def test_counts_sites(self):
        r = self.rows()[("org.lwjgl.opengl.GL11", "glBindTexture", "(II)V")]
        self.assertEqual(r[3], 3)
        self.assertEqual(set(r[4].split(",")), {"zombie.A", "zombie.B"})

    def test_inventory_overloads(self):
        keys = [k for k in self.rows() if k[1] == "glBufferData"]
        self.assertEqual(len(keys), 2)

    def test_ignores_non_gl(self):
        self.assertFalse([k for k in self.rows() if "GLFW" in k[0]])


if __name__ == "__main__":
    unittest.main()
