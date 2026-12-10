package org.gms.scripting;

import net.jcip.annotations.ThreadSafe;

import javax.script.Invocable;
import javax.script.ScriptException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread safe wrapper around Invocable.
 * Needed to get around the restriction that GraalVM imposes on evaluated scripts: no concurrent access allowed.
 */
@ThreadSafe
public class SynchronizedInvocable implements Invocable {
    private final Invocable invocable;
    private final ReentrantLock lock;

    private SynchronizedInvocable(Invocable invocable, ReentrantLock lock) {
        this.invocable = invocable;
        this.lock = lock;
    }

    public static Invocable of(Invocable invocable) {
        return of(invocable, new ReentrantLock());
    }

    public static Invocable of(Invocable invocable, ReentrantLock lock) {
        return new SynchronizedInvocable(invocable, lock);
    }

    @Override
    public Object invokeMethod(Object thiz, String name, Object... args) throws ScriptException, NoSuchMethodException {
        lock.lock();
        try {
            return invocable.invokeMethod(thiz, name, args);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Object invokeFunction(String name, Object... args) throws ScriptException, NoSuchMethodException {
        lock.lock();
        try {
            return invocable.invokeFunction(name, args);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public <T> T getInterface(Class<T> clasz) {
        lock.lock();
        try {
            return invocable.getInterface(clasz);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public <T> T getInterface(Object thiz, Class<T> clasz) {
        lock.lock();
        try {
            return invocable.getInterface(thiz, clasz);
        } finally {
            lock.unlock();
        }
    }
}
