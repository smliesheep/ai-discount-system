package com.discount.ai.tools;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * 打印类中 public static final 常量（枚举值也适用），用于核实枚举常量名。
 * 用法: java com.discount.ai.tools.ConstDump <全限定类名> [全限定类名2 ...]
 */
public final class ConstDump {

    public static void main(String[] args) throws Exception {
        for (String name : args) {
            Class<?> c = Class.forName(name);
            System.out.println("=== " + c.getName() + (c.isEnum() ? " (enum)" : "") + " ===");
            if (c.isEnum()) {
                Arrays.stream(c.getEnumConstants()).forEach(v -> System.out.println("  " + v));
            }
            for (Field f : c.getFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    try {
                        System.out.println("  " + f.getName() + " = " + f.get(null));
                    } catch (Exception e) {
                        System.out.println("  " + f.getName() + " = <" + e.getMessage() + ">");
                    }
                }
            }
        }
    }
}
