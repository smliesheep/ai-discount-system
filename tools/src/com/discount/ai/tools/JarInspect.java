package com.discount.ai.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 列出 jar 包内匹配的条目，用于核实自动装配类名与 spring.factories。
 * 用法: java com.discount.ai.tools.JarInspect <jar> [keyword]
 */
public final class JarInspect {

    public static void main(String[] args) throws IOException {
        Path jar = Paths.get(args[0]);
        String keyword = args.length > 1 ? args[1] : "";
        try (JarFile jf = new JarFile(jar.toFile())) {
            Enumeration<JarEntry> e = jf.entries();
            while (e.hasMoreElements()) {
                String name = e.nextElement().getName();
                if (keyword.isEmpty() || name.contains(keyword)) {
                    System.out.println(name);
                }
            }
        }
    }

    /** 打印 spring.factories / AutoConfiguration.imports 内容 */
    public static void imports(Path jar, String resource) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.getName().equals(resource)) {
                    System.out.println(new String(zis.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        }
    }
}
