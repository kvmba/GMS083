package org.gms.client;

import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JobInitializationTest {
    @Test
    void lookupWorksBeforeTheHostStarts() throws Exception {
        URL hostClasses = Job.class.getProtectionDomain().getCodeSource().getLocation();
        // A fresh loader exercises the initializer even if other tests already used Job.
        try (var loader = new URLClassLoader(new URL[]{hostClasses}, ClassLoader.getPlatformClassLoader())) {
            Class<?> jobType = Class.forName(Job.class.getName(), true, loader);
            Enum<?> hero = (Enum<?>) jobType.getMethod("getById", int.class).invoke(null, 112);
            assertEquals("HERO", hero.name());
        }
    }
}
