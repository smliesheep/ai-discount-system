package com.discount.ai.tools;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 打印某个类的 public static 工厂/构建入口方法（不带参数的），
 * 用于快速确认 {Class}.builder() 是否存在及其返回类型。
 * 用法: java com.discount.ai.tools.FactoryDump <全限定类名> [...]
 */
public final class FactoryDump {

    public static void main(String[] args) throws Exception {
        for (String name : args) {
            Class<?> c = Class.forName(name);
            System.out.println("=== " + c.getName() + " ===");
            for (Method m : c.getMethods()) {
                if (java.lang.reflect.Modifier.isStatic(m.getModifiers())
                        && m.getParameterCount() == 0
                        && (m.getName().equals("builder") || m.getName().equals("create")
                            || m.getName().equals("defaultOptions") || m.getName().startsWith("get"))) {
                    System.out.println("  static " + m.getReturnType().getName() + " " + m.getName() + "()");
                }
            }
            // 同时打印实例方法的 setter/with 风格（用于 Builder 类）
            System.out.println("  -- 实例方法(以 with/set/ 前缀) --");
            System.out.println("  " + Arrays.stream(c.getMethods())
                    .filter(m -> !java.lang.reflect.Modifier.isStatic(m.getModifiers()))
                    .map(Method::getName)
                    .distinct()
                    .limit(60)
                    .collect(Collectors.joining(", ")));
        }
    }
}
