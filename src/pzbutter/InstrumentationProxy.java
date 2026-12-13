package pzbutter;

import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;

/** An Instrumentation that hands every call to {@link #d}; subclasses override the calls they change (HookSafety, RetransformBatch). */
class InstrumentationProxy implements Instrumentation {
    final Instrumentation d;

    InstrumentationProxy(Instrumentation d) { this.d = d; }

    @Override public void redefineClasses(ClassDefinition... defs) throws ClassNotFoundException, UnmodifiableClassException { d.redefineClasses(defs); }
    @Override public void retransformClasses(Class<?>... cs) throws UnmodifiableClassException { d.retransformClasses(cs); }
    @Override public void addTransformer(ClassFileTransformer t, boolean canRetransform) { d.addTransformer(t, canRetransform); }
    @Override public void addTransformer(ClassFileTransformer t) { d.addTransformer(t); }
    @Override public boolean removeTransformer(ClassFileTransformer t) { return d.removeTransformer(t); }
    @Override public boolean isRetransformClassesSupported() { return d.isRetransformClassesSupported(); }
    @Override public boolean isRedefineClassesSupported() { return d.isRedefineClassesSupported(); }
    @Override public boolean isModifiableClass(Class<?> c) { return d.isModifiableClass(c); }
    @Override @SuppressWarnings("rawtypes") public Class[] getAllLoadedClasses() { return d.getAllLoadedClasses(); }
    @Override @SuppressWarnings("rawtypes") public Class[] getInitiatedClasses(ClassLoader l) { return d.getInitiatedClasses(l); }
    @Override public long getObjectSize(Object o) { return d.getObjectSize(o); }
    @Override public void appendToBootstrapClassLoaderSearch(JarFile j) { d.appendToBootstrapClassLoaderSearch(j); }
    @Override public void appendToSystemClassLoaderSearch(JarFile j) { d.appendToSystemClassLoaderSearch(j); }
    @Override public boolean isNativeMethodPrefixSupported() { return d.isNativeMethodPrefixSupported(); }
    @Override public void setNativeMethodPrefix(ClassFileTransformer t, String prefix) { d.setNativeMethodPrefix(t, prefix); }
    @Override public void redefineModule(Module m, Set<Module> reads, Map<String, Set<Module>> exports, Map<String, Set<Module>> opens,
                                         Set<Class<?>> uses, Map<Class<?>, List<Class<?>>> provides) { d.redefineModule(m, reads, exports, opens, uses, provides); }
    @Override public boolean isModifiableModule(Module m) { return d.isModifiableModule(m); }
}
