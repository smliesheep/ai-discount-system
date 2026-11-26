package com.discount.ai.tools;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 打印类的方法与构造器签名，用于核实第三方库（如 Spring AI）的真实 API。
 * 用法: java -cp <cp> com.discount.ai.tools.ApiDump <全限定类名> [关键字过滤]
 */
public final class ApiDump {

    public static void main(String[] args) throws Exception {
        String className = args[0];
        String filter = args.length > 1 ? args[1] : "";
        Class<?> c = Class.forName(className);
        System.out.println("=== " + c.getName() + " ===");
        System.out.println("-- 构造器 --");
        for (Constructor<?> ct : c.getConstructors()) {
            System.out.println("  " + shortName(ct.toString()));
        }
        System.out.println("-- public 方法（含静态）--");
        Arrays.stream(c.getMethods())
                .filter(m -> m.getDeclaringClass() == c || m.getDeclaringClass().getName().startsWith("org.spring"))
                .filter(m -> filter.isEmpty() || m.getName().toLowerCase().contains(filter.toLowerCase()))
                .sorted((a, b) -> a.getName().compareTo(b.getName()))
                .forEach(m -> System.out.println("  " + (Modifier.isStatic(m.getModifiers()) ? "static " : "")
                        + shortName(m.getReturnType().getSimpleName()) + " " + m.getName() + "("
                        + Arrays.stream(m.getParameterTypes())
                                .map(t -> shortName(t.getSimpleName()))
                                .collect(Collectors.joining(", "))
                        + ")"));
        System.out.println("-- 嵌套类型 --");
        for (Class<?> n : c.getDeclaredClasses()) {
            System.out.println("  " + n.getSimpleName());
        }
    }

    private static String shortName(String s) {
        return s.replaceAll("org\\.springframework\\.ai\\.[a-zA-Z0-9_.]*\\.", "")
                .replaceAll("java\\.[a-zA-Z0-9_.]*\\.", "")
                .replaceAll("com\\.alibaba\\.cloud\\.ai\\.[a-zA-Z0-9_.]*\\.", "");
    }
}
