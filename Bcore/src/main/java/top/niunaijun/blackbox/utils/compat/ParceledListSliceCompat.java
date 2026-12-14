package top.niunaijun.blackbox.utils.compat;

import java.lang.reflect.Method;
import java.util.List;

import black.android.content.pm.BRParceledListSlice;

public class ParceledListSliceCompat {

	public static boolean isReturnParceledListSlice(Method method) {
		return method != null && method.getReturnType() == BRParceledListSlice.getRealClass();
	}

	public static boolean isParceledListSlice(Object obj) {
		return obj != null && obj.getClass() == BRParceledListSlice.getRealClass();
	}

	public static Object create(List<?> list) {
		Object slice = BRParceledListSlice.get()._new(list);
		if (slice != null) {
			return slice;
		} else {
			slice = BRParceledListSlice.get()._new();
		}
		for (Object item : list) {
			BRParceledListSlice.get(slice).append(item);
		}
		BRParceledListSlice.get(slice).setLastSlice(true);
		return slice;
	}

	/**
	 * Newer Android versions (e.g. 17) return other list wrappers (such as PackageInfoList) from some
	 * IPackageManager calls instead of ParceledListSlice. If our result does not fit the method's
	 * declared return type, rebuild it in the type the framework expects.
	 */
	public static Object adapt(Method method, Object result) {
		if (result == null || method == null) return result;
		Class<?> rt = method.getReturnType();
		if (rt.isPrimitive() || rt == void.class || rt.isInstance(result)) return result;
		if (!isParceledListSlice(result)) return result;
		try {
			List<?> list = BRParceledListSlice.get(result).getList();
			for (java.lang.reflect.Constructor<?> c : rt.getDeclaredConstructors()) {
				Class<?>[] p = c.getParameterTypes();
				if (p.length == 1 && p[0].isAssignableFrom(java.util.ArrayList.class)) {
					c.setAccessible(true);
					return c.newInstance(new java.util.ArrayList<>(list));
				}
			}
			for (Method m : rt.getDeclaredMethods()) {
				Class<?>[] p = m.getParameterTypes();
				if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) && m.getReturnType() == rt
						&& p.length == 1 && p[0].isAssignableFrom(java.util.ArrayList.class)) {
					m.setAccessible(true);
					return m.invoke(null, new java.util.ArrayList<>(list));
				}
			}
			for (java.lang.reflect.Constructor<?> c : rt.getDeclaredConstructors()) {
				Class<?>[] p = c.getParameterTypes();
				if (p.length == 1 && p[0].isInstance(result)) {
					c.setAccessible(true);
					return c.newInstance(result);
				}
			}
			android.util.Log.e("ParceledListSliceCompat", "No way to build " + rt.getName() + " for " + method.getName());
		} catch (Throwable t) {
			android.util.Log.e("ParceledListSliceCompat", "adapt failed for " + rt.getName(), t);
		}
		return result;
	}
}
