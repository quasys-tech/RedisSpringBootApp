package testfixtures.outside;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test-only class outside {@code com.quasys}. Counts every instantiation, so tests can prove
 * that JSON read from Redis never creates it.
 */
public class Canary {

    public static final AtomicInteger INSTANCES = new AtomicInteger();

    private String name;

    public Canary() {
        INSTANCES.incrementAndGet();
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
