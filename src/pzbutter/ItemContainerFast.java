package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.util.function.Consumer;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Predicate;
import zombie.characters.IsoGameCharacter;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.DrainableComboItem;
import zombie.inventory.types.InventoryContainer;
import zombie.scripting.objects.ItemTag;
import zombie.util.lambda.Invokers;

/**
 * Fast ItemContainer ArrayList.get scans:
 * - Zero-allocation single-pass getCount, getCountRecurse, getBest, getBestRecurse, getUsesRecurse (eliminates pooled ArrayList allocation/copying).
 * - Lazy 0/1-bag fast path in getFirstRecurse, getSomeRecurse, getAllRecurse, findItem, getItemFromType, getItemFromTag (avoids TL_itemListPool alloc/release when 0 or 1 sub-containers).
 * - Regex-free dot split and hoisted items reference in getItemFromType / getItemFromTag.
 */
public final class ItemContainerFast {
    private ItemContainerFast() {}

    static final String CLS = "zombie/inventory/ItemContainer";

    public static int getCount(ItemContainer c, Predicate<InventoryItem> predicate) {
        ArrayList<InventoryItem> items = c.items;
        int count = 0;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else if (predicate.test(item)) {
                count++;
            }
        }
        return count;
    }

    public static int getCountRecurse(ItemContainer c, Predicate<InventoryItem> predicate) {
        ArrayList<InventoryItem> items = c.items;
        int count = 0;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else {
                if (predicate.test(item)) count++;
                if (item instanceof InventoryContainer bag) {
                    if (firstBag == null) firstBag = bag;
                    else {
                        if (extraBags == null) extraBags = new ArrayList<>(4);
                        extraBags.add(bag);
                    }
                }
            }
        }
        if (firstBag != null) {
            count += getCountRecurse(firstBag.getInventory(), predicate);
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    count += getCountRecurse(extraBags.get(i).getInventory(), predicate);
                }
            }
        }
        return count;
    }

    public static InventoryItem getFirstRecurse(ItemContainer c, Predicate<InventoryItem> predicate) {
        ArrayList<InventoryItem> items = c.items;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else {
                if (predicate.test(item)) return item;
                if (item instanceof InventoryContainer bag) {
                    if (firstBag == null) firstBag = bag;
                    else {
                        if (extraBags == null) extraBags = new ArrayList<>(4);
                        extraBags.add(bag);
                    }
                }
            }
        }
        if (firstBag != null) {
            InventoryItem found = getFirstRecurse(firstBag.getInventory(), predicate);
            if (found != null) return found;
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    found = getFirstRecurse(extraBags.get(i).getInventory(), predicate);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    public static ArrayList<InventoryItem> getSomeRecurse(ItemContainer c, Predicate<InventoryItem> predicate, int count, ArrayList<InventoryItem> result) {
        ArrayList<InventoryItem> items = c.items;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else {
                if (predicate.test(item)) {
                    result.add(item);
                    if (result.size() >= count) return result;
                }
                if (item instanceof InventoryContainer bag) {
                    if (firstBag == null) firstBag = bag;
                    else {
                        if (extraBags == null) extraBags = new ArrayList<>(4);
                        extraBags.add(bag);
                    }
                }
            }
        }
        if (firstBag != null) {
            getSomeRecurse(firstBag.getInventory(), predicate, count, result);
            if (result.size() < count && extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    getSomeRecurse(extraBags.get(i).getInventory(), predicate, count, result);
                    if (result.size() >= count) break;
                }
            }
        }
        return result;
    }

    public static ArrayList<InventoryItem> getAllRecurse(ItemContainer c, Predicate<InventoryItem> predicate, ArrayList<InventoryItem> result) {
        ArrayList<InventoryItem> items = c.items;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else {
                if (predicate.test(item)) result.add(item);
                if (item instanceof InventoryContainer bag) {
                    if (firstBag == null) firstBag = bag;
                    else {
                        if (extraBags == null) extraBags = new ArrayList<>(4);
                        extraBags.add(bag);
                    }
                }
            }
        }
        if (firstBag != null) {
            getAllRecurse(firstBag.getInventory(), predicate, result);
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    getAllRecurse(extraBags.get(i).getInventory(), predicate, result);
                }
            }
        }
        return result;
    }

    public static InventoryItem getBest(ItemContainer c, Predicate<InventoryItem> predicate, Comparator<InventoryItem> comparator) {
        ArrayList<InventoryItem> items = c.items;
        InventoryItem best = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else if (predicate.test(item)) {
                if (best == null || comparator.compare(item, best) > 0) best = item;
            }
        }
        return best;
    }

    public static InventoryItem getBestRecurse(ItemContainer c, Predicate<InventoryItem> predicate, Comparator<InventoryItem> comparator) {
        return getBestRecurse0(c, predicate, comparator, null);
    }

    private static InventoryItem getBestRecurse0(ItemContainer c, Predicate<InventoryItem> predicate, Comparator<InventoryItem> comparator, InventoryItem best) {
        ArrayList<InventoryItem> items = c.items;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else {
                if (predicate.test(item)) {
                    if (best == null || comparator.compare(item, best) > 0) best = item;
                }
                if (item instanceof InventoryContainer bag) {
                    if (firstBag == null) firstBag = bag;
                    else {
                        if (extraBags == null) extraBags = new ArrayList<>(4);
                        extraBags.add(bag);
                    }
                }
            }
        }
        if (firstBag != null) {
            best = getBestRecurse0(firstBag.getInventory(), predicate, comparator, best);
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    best = getBestRecurse0(extraBags.get(i).getInventory(), predicate, comparator, best);
                }
            }
        }
        return best;
    }

    public static int getUsesRecurse(ItemContainer c, Predicate<InventoryItem> predicate) {
        ArrayList<InventoryItem> items = c.items;
        int count = 0;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else {
                if (predicate.test(item)) {
                    count += item instanceof DrainableComboItem d ? d.getCurrentUses() : 1;
                }
                if (item instanceof InventoryContainer bag) {
                    if (firstBag == null) firstBag = bag;
                    else {
                        if (extraBags == null) extraBags = new ArrayList<>(4);
                        extraBags.add(bag);
                    }
                }
            }
        }
        if (firstBag != null) {
            count += getUsesRecurse(firstBag.getInventory(), predicate);
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    count += getUsesRecurse(extraBags.get(i).getInventory(), predicate);
                }
            }
        }
        return count;
    }

    public static <T> InventoryItem findItem(ItemContainer c, T itemToCompare, Invokers.Params2.Boolean.ICallback<T, InventoryItem> predicate, boolean doInv) {
        ArrayList<InventoryItem> items = c.items;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                items.remove(i);
                i--;
                n--;
            } else {
                if (predicate.accept(itemToCompare, item)) return item;
                if (doInv && item instanceof InventoryContainer bag && bag.getInventory() != null) {
                    if (firstBag == null) firstBag = bag;
                    else if (firstBag != bag && !firstBag.equals(bag)) {
                        if (extraBags == null) {
                            extraBags = new ArrayList<>(4);
                            extraBags.add(bag);
                        } else if (!extraBags.contains(bag)) {
                            extraBags.add(bag);
                        }
                    }
                }
            }
        }
        if (firstBag != null) {
            InventoryItem found = findItem(firstBag.getInventory(), itemToCompare, predicate, true);
            if (found != null) return found;
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    found = findItem(extraBags.get(i).getInventory(), itemToCompare, predicate, true);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    private static String stripDotPrefix(String type) {
        int dot = type.indexOf('.');
        if (dot < 0) return type;
        if (dot + 1 < type.length()) {
            int dot2 = type.indexOf('.', dot + 1);
            return dot2 < 0 ? type.substring(dot + 1) : type.substring(dot + 1, dot2);
        }
        return type.split("\\.")[1];   // preserve stock exception if string ends with '.'
    }

    public static InventoryItem getItemFromType(ItemContainer c, String type, IsoGameCharacter chr, boolean notEquipped, boolean ignoreBroken, boolean includeInv) {
        return getItemFromType0(c, stripDotPrefix(type), chr, notEquipped, ignoreBroken, includeInv);
    }

    private static InventoryItem getItemFromType0(ItemContainer c, String type, IsoGameCharacter chr, boolean notEquipped, boolean ignoreBroken, boolean includeInv) {
        ArrayList<InventoryItem> items = c.items;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (!type.equals(item.getType()) && !type.equals(item.getFullType())) {
                if (includeInv && item instanceof InventoryContainer bag && bag.getInventory() != null) {
                    if (firstBag == null) firstBag = bag;
                    else if (firstBag != bag && !firstBag.equals(bag)) {
                        if (extraBags == null) {
                            extraBags = new ArrayList<>(4);
                            extraBags.add(bag);
                        } else if (!extraBags.contains(bag)) {
                            extraBags.add(bag);
                        }
                    }
                }
            } else if ((!notEquipped || chr == null || !chr.isEquippedClothing(item)) && (!ignoreBroken || !item.isBroken())) {
                return item;
            }
        }
        if (firstBag != null) {
            InventoryItem found = getItemFromType0(firstBag.getInventory(), type, chr, notEquipped, ignoreBroken, true);
            if (found != null) return found;
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    found = getItemFromType0(extraBags.get(i).getInventory(), type, chr, notEquipped, ignoreBroken, true);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    public static InventoryItem getItemFromTag(ItemContainer c, ItemTag itemTag, IsoGameCharacter chr, boolean notEquipped, boolean ignoreBroken, boolean includeInv) {
        ArrayList<InventoryItem> items = c.items;
        InventoryContainer firstBag = null;
        ArrayList<InventoryContainer> extraBags = null;
        for (int i = 0, n = items.size(); i < n; i++) {
            InventoryItem item = items.get(i);
            if (item.hasTag(itemTag)) {
                if ((!notEquipped || chr == null || !chr.isEquippedClothing(item)) && (!ignoreBroken || !item.isBroken())) {
                    return item;
                }
            } else if (includeInv && item instanceof InventoryContainer bag && bag.getInventory() != null) {
                if (firstBag == null) firstBag = bag;
                else if (firstBag != bag && !firstBag.equals(bag)) {
                    if (extraBags == null) {
                        extraBags = new ArrayList<>(4);
                        extraBags.add(bag);
                    } else if (!extraBags.contains(bag)) {
                        extraBags.add(bag);
                    }
                }
            }
        }
        if (firstBag != null) {
            InventoryItem found = getItemFromTag(firstBag.getInventory(), itemTag, chr, notEquipped, ignoreBroken, true);
            if (found != null) return found;
            if (extraBags != null) {
                for (int i = 0, n = extraBags.size(); i < n; i++) {
                    found = getItemFromTag(extraBags.get(i).getInventory(), itemTag, chr, notEquipped, ignoreBroken, true);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CLS)) return Miss.because("ItemContainerFast.rewrite: wrong class");
        ClassDesc self = ClassDesc.of("pzbutter.ItemContainerFast");
        ClassDesc ic = ClassDesc.of("zombie.inventory.ItemContainer");
        ClassDesc ii = ClassDesc.of("zombie.inventory.InventoryItem");
        ClassDesc al = ClassDesc.of("java.util.ArrayList");
        ClassDesc pred = ClassDesc.of("java.util.function.Predicate");
        ClassDesc cmp = ClassDesc.of("java.util.Comparator");
        ClassDesc cbCls = ClassDesc.of("zombie.util.lambda.Invokers$Params2$Boolean$ICallback");
        ClassDesc igc = ClassDesc.of("zombie.characters.IsoGameCharacter");
        ClassDesc tag = ClassDesc.of("zombie.scripting.objects.ItemTag");

        int[] count = {0};
        ClassTransform ct = (classBuilder, elem) -> {
            if (elem instanceof MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                String d = mm.methodType().stringValue();
                Consumer<CodeBuilder> body = null;
                if (n.equals("getCount") && d.equals("(Ljava/util/function/Predicate;)I")) {
                    body = cb -> cb.aload(0).aload(1).invokestatic(self, "getCount", MethodTypeDesc.of(ConstantDescs.CD_int, ic, pred)).ireturn();
                } else if (n.equals("getCountRecurse") && d.equals("(Ljava/util/function/Predicate;)I")) {
                    body = cb -> cb.aload(0).aload(1).invokestatic(self, "getCountRecurse", MethodTypeDesc.of(ConstantDescs.CD_int, ic, pred)).ireturn();
                } else if (n.equals("getFirstRecurse") && d.equals("(Ljava/util/function/Predicate;)Lzombie/inventory/InventoryItem;")) {
                    body = cb -> cb.aload(0).aload(1).invokestatic(self, "getFirstRecurse", MethodTypeDesc.of(ii, ic, pred)).areturn();
                } else if (n.equals("getSomeRecurse") && d.equals("(Ljava/util/function/Predicate;ILjava/util/ArrayList;)Ljava/util/ArrayList;")) {
                    body = cb -> cb.aload(0).aload(1).iload(2).aload(3).invokestatic(self, "getSomeRecurse", MethodTypeDesc.of(al, ic, pred, ConstantDescs.CD_int, al)).areturn();
                } else if (n.equals("getAllRecurse") && d.equals("(Ljava/util/function/Predicate;Ljava/util/ArrayList;)Ljava/util/ArrayList;")) {
                    body = cb -> cb.aload(0).aload(1).aload(2).invokestatic(self, "getAllRecurse", MethodTypeDesc.of(al, ic, pred, al)).areturn();
                } else if (n.equals("getBest") && d.equals("(Ljava/util/function/Predicate;Ljava/util/Comparator;)Lzombie/inventory/InventoryItem;")) {
                    body = cb -> cb.aload(0).aload(1).aload(2).invokestatic(self, "getBest", MethodTypeDesc.of(ii, ic, pred, cmp)).areturn();
                } else if (n.equals("getBestRecurse") && d.equals("(Ljava/util/function/Predicate;Ljava/util/Comparator;)Lzombie/inventory/InventoryItem;")) {
                    body = cb -> cb.aload(0).aload(1).aload(2).invokestatic(self, "getBestRecurse", MethodTypeDesc.of(ii, ic, pred, cmp)).areturn();
                } else if (n.equals("getUsesRecurse") && d.equals("(Ljava/util/function/Predicate;)I")) {
                    body = cb -> cb.aload(0).aload(1).invokestatic(self, "getUsesRecurse", MethodTypeDesc.of(ConstantDescs.CD_int, ic, pred)).ireturn();
                } else if (n.equals("findItem") && d.equals("(Ljava/lang/Object;Lzombie/util/lambda/Invokers$Params2$Boolean$ICallback;Z)Lzombie/inventory/InventoryItem;")) {
                    body = cb -> cb.aload(0).aload(1).aload(2).iload(3).invokestatic(self, "findItem", MethodTypeDesc.of(ii, ic, ConstantDescs.CD_Object, cbCls, ConstantDescs.CD_boolean)).areturn();
                } else if (n.equals("getItemFromType") && d.equals("(Ljava/lang/String;Lzombie/characters/IsoGameCharacter;ZZZ)Lzombie/inventory/InventoryItem;")) {
                    body = cb -> cb.aload(0).aload(1).aload(2).iload(3).iload(4).iload(5).invokestatic(self, "getItemFromType", MethodTypeDesc.of(ii, ic, ConstantDescs.CD_String, igc, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean)).areturn();
                } else if (n.equals("getItemFromTag") && d.equals("(Lzombie/scripting/objects/ItemTag;Lzombie/characters/IsoGameCharacter;ZZZ)Lzombie/inventory/InventoryItem;")) {
                    body = cb -> cb.aload(0).aload(1).aload(2).iload(3).iload(4).iload(5).invokestatic(self, "getItemFromTag", MethodTypeDesc.of(ii, ic, tag, igc, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean)).areturn();
                }
                if (body != null) {
                    count[0]++;
                    Consumer<CodeBuilder> fn = body;
                    classBuilder.transformMethod(mm, (mb, me) -> {
                        if (me instanceof CodeModel) mb.withCode(fn);
                        else mb.with(me);
                    });
                    return;
                }
            }
            classBuilder.with(elem);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ct);
        return count[0] == 11 ? out : Miss.because("ItemContainerFast.rewrite: matched " + count[0] + " of 11 methods");
    }
}
