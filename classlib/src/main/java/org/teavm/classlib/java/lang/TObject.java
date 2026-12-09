/*
 *  Copyright 2013 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.teavm.classlib.java.lang;

import java.util.ArrayDeque;
import java.util.Queue;
import org.teavm.backend.wasm.runtime.WasmGCSupport;
import org.teavm.classlib.PlatformDetector;
import org.teavm.dependency.PluggableDependency;
import org.teavm.interop.Address;
import org.teavm.interop.Async;
import org.teavm.interop.AsyncCallback;
import org.teavm.interop.DelegateTo;
import org.teavm.interop.NoSideEffects;
import org.teavm.interop.Rename;
import org.teavm.interop.Structure;
import org.teavm.interop.Superclass;
import org.teavm.interop.Unmanaged;
import org.teavm.platform.Platform;
import org.teavm.platform.PlatformObject;
import org.teavm.platform.PlatformRunnable;
import org.teavm.runtime.Allocator;
import org.teavm.runtime.EventQueue;
import org.teavm.runtime.RuntimeArray;
import org.teavm.runtime.RuntimeClass;
import org.teavm.runtime.RuntimeObject;
import org.teavm.runtime.Threads;
import org.teavm.runtime.reflect.ClassInfo;
@Superclass("")
public class TObject {
    Monitor monitor;

    static class Monitor {
        Queue<PlatformRunnable> enteringThreads;
        NotifyListener firstNotifyListener;
        NotifyListener lastNotifyListener;
        TThread owner;
        int count;
        int id;

        Monitor() {
            this.owner = TThread.currentThread();
        }
    }

    static void monitorEnterSync(TObject o) {
        if (Thread.currentThread() == null) {
            return;
        }
        if (o.monitor == null) {
            createMonitor(o);
        }
        if (o.monitor.owner == null) {
            o.monitor.owner = TThread.currentThread();
        } else if (o.monitor.owner != TThread.currentThread()) {
            throw new IllegalStateException("Can't enter monitor from another thread synchronously");
        }
        o.monitor.count++;
    }

    static void monitorExitSync(TObject o) {
        if (Thread.currentThread() == null) {
            return;
        }
        if (o.isEmptyMonitor() || o.monitor.owner != TThread.currentThread()) {
            throw new TIllegalMonitorStateException();
        }
        if (--o.monitor.count == 0) {
            o.monitor.owner = null;
        }
        o.isEmptyMonitor();
    }

    static void monitorEnter(TObject o) {
        monitorEnter(o, 1);
    }

    static void monitorEnter(TObject o, int count) {
        if (o.monitor == null) {
           createMonitor(o);
        }
        if (o.monitor.owner == null) {
            o.monitor.owner = TThread.currentThread();
        }
        if (o.monitor.owner != TThread.currentThread()) {
            monitorEnterWait(o, count);
        } else {
            o.monitor.count += count;
        }
    }

    private static void createMonitor(TObject o) {
        if (PlatformDetector.isWebAssemblyGC()) {
            int hashCode = o.wasmGCIdentity();
            o.monitor = new Monitor();
            o.monitor.id = hashCode;
        } else if (PlatformDetector.isLowLevel()) {
            int hashCode = hashCodeLowLevel(o);
            o.monitor = new Monitor();
            o.monitor.id = hashCode;
        } else {
            o.monitor = new Monitor();
        }
    }

    @Async
    static native void monitorEnterWait(TObject o, int count);

    static void monitorEnterWait(TObject o, int count, AsyncCallback<Void> callback) {
        TThread thread = TThread.currentThread();
        if (o.monitor == null) {
            createMonitor(o);
            TThread.setCurrentThread(thread);
            o.monitor.count += count;
            callback.complete(null);
            return;
        } else if (o.monitor.owner == null) {
            o.monitor.owner = thread;
            TThread.setCurrentThread(thread);
            o.monitor.count += count;
            callback.complete(null);
            return;
        }

        Monitor monitor = o.monitor;
        if (monitor.enteringThreads == null) {
            monitor.enteringThreads = new ArrayDeque<>();
        }
        monitor.enteringThreads.add(() -> {
            TThread.setCurrentThread(thread);
            o.monitor.owner = thread;
            o.monitor.count += count;
            callback.complete(null);
        });
    }

    static void monitorExit(TObject o) {
        monitorExit(o, 1);
    }

    static void monitorExit(TObject o, int count) {
        if (o.isEmptyMonitor() || o.monitor.owner != TThread.currentThread()) {
            throw new TIllegalMonitorStateException();
        }

        Monitor monitor = o.monitor;
        monitor.count -= count;
        if (monitor.count > 0) {
            return;
        }

        monitor.owner = null;
        if (monitor.enteringThreads != null && !monitor.enteringThreads.isEmpty()) {
            EventQueue.offer(() -> waitForOtherThreads(o));
        } else {
            o.isEmptyMonitor();
        }
    }

    private static void waitForOtherThreads(TObject o) {
        if (o.isEmptyMonitor() || o.monitor.owner != null) {
            return;
        }
        Monitor monitor = o.monitor;
        if (monitor.enteringThreads != null && !monitor.enteringThreads.isEmpty()) {
            var enteringThreads = monitor.enteringThreads;
            PlatformRunnable r = enteringThreads.remove();
            if (enteringThreads.isEmpty()) {
                monitor.enteringThreads = null;
            }
            r.run();
        }
    }

    final boolean isEmptyMonitor() {
        Monitor monitor = this.monitor;
        if (monitor == null) {
            return true;
        }
        if (monitor.owner == null
                && (monitor.enteringThreads == null || monitor.enteringThreads.isEmpty())
                && monitor.firstNotifyListener == null) {
            deleteMonitor();
            return true;
        } else {
            return false;
        }
    }

    private void deleteMonitor() {
        if (PlatformDetector.isLowLevel()) {
            int id = monitor.id;
            setHashCodeLowLevel(this, id);
        } else if (PlatformDetector.isWebAssemblyGC()) {
            setWasmGCIdentity(monitor.id);
        } else {
            monitor = null;
        }
    }

    static boolean holdsLock(TObject o) {
        return o.monitor != null && o.monitor.owner == TThread.currentThread();
    }

    @Rename("fakeInit")
    public TObject() {
    }

    @Rename("<init>")
    private void init() {
    }

    @Rename("getClass")
    public final TClass<?> getClass0() {
        return (TClass<?>) (Object) getObjectClassInfo(this).classObject();
    }

    public static native ClassInfo getObjectClassInfo(Object obj);

    @Override
    public int hashCode() {
        return identity();
    }

    @Override
    public boolean equals(Object obj) {
        return equals0((TObject) obj);
    }

    @Rename("equals")
    public boolean equals0(TObject other) {
        return this == other;
    }

    @Override
    public String toString() {
        return getClass().getName() + "@" + TInteger.toHexString(identity());
    }

    private String obfuscatedToString() {
        return "<java_object>@" + Integer.toHexString(identity());
    }

    final int identity() {
        if (PlatformDetector.isWebAssemblyGC()) {
            var identity = wasmGCIdentity();
            if (identity < 0) {
                var monitor = this.monitor;
                if (monitor != null) {
                    if (monitor.id < 0) {
                        monitor.id = WasmGCSupport.nextObjectId() & 0x7fffffff;
                    }
                    return monitor.id;
                } else {
                    identity = WasmGCSupport.nextObjectId() & 0x7fffffff;
                    setWasmGCIdentity(identity);
                }
            }
            return identity;
        } else if (PlatformDetector.isLowLevel()) {
            Monitor monitor = this.monitor;
            if (monitor == null) {
                int hashCode = hashCodeLowLevel(this);
                if (hashCode == 0) {
                    hashCode = identityLowLevel();
                    setHashCodeLowLevel(this, hashCode);
                }
                return hashCode;
            } else {
                int hashCode = monitor.id;
                if (hashCode == 0) {
                    hashCode = identityLowLevel();
                    monitor.id = hashCode;
                }
                return hashCode;
            }
        }
        PlatformObject platformThis = Platform.getPlatformObject(this);
        if (platformThis.getId() == 0) {
            platformThis.setId(Platform.nextObjectId());
        }
        return Platform.getPlatformObject(this).getId();
    }

    private native int wasmGCIdentity();

    private native void setWasmGCIdentity(int identity);

    @DelegateTo("hashCodeLowLevelImpl")
    @NoSideEffects
    @Unmanaged
    private static native int hashCodeLowLevel(TObject obj);

    @Unmanaged
    private static int hashCodeLowLevelImpl(RuntimeObject obj) {
        return obj.hashCode;
    }

    @DelegateTo("setHashCodeLowLevelImpl")
    @NoSideEffects
    @Unmanaged
    private static native void setHashCodeLowLevel(TObject obj, int value);

    @Unmanaged
    private static void setHashCodeLowLevelImpl(RuntimeObject obj, int value) {
        obj.hashCode = value;
    }

    @Unmanaged
    private static int identityLowLevel() {
        int result = RuntimeObject.nextId++ & 0x7fffffff;
        if (result == 0) {
            result = RuntimeObject.nextId++ & 0x7fffffff;
        }
        return result;
    }

    @DelegateTo("identityOrMonitorLowLevel")
    @NoSideEffects
    private native int identityOrMonitor();

    private static int identityOrMonitorLowLevel(RuntimeObject object) {
        return object.hashCode;
    }

    @DelegateTo("setIdentityLowLevel")
    @NoSideEffects
    native void setIdentity(int id);

    private static void setIdentityLowLevel(RuntimeObject object, int id) {
        object.hashCode = id;
    }

    @Override
    @DelegateTo("cloneLowLevel")
    @PluggableDependency(ObjectDependencyPlugin.class)
    protected Object clone() throws TCloneNotSupportedException {
        if (PlatformDetector.isWebAssemblyGC()) {
            return cloneObject();
        }
        var cls = ((TClass<?>) (Object) getClass()).getClassInfo();
        if (!(this instanceof TCloneable) && cls.itemType() == null) {
            throw new TCloneNotSupportedException();
        }
        Object result = Platform.clone(this);
        Platform.getPlatformObject(result).setId(Platform.nextObjectId());
        return result;
    }

    private native TObject cloneObject();

    @SuppressWarnings("unused")
    private static RuntimeObject cloneLowLevel(RuntimeObject self) {
        RuntimeClass cls = RuntimeClass.getClass(self);
        int skip = Structure.sizeOf(RuntimeObject.class);
        int size;
        RuntimeObject copy;
        if (cls.itemType == null) {
            copy = Allocator.allocate(cls).toStructure();
            size = cls.size;
        } else {
            RuntimeArray array = (RuntimeArray) self;
            copy = Allocator.allocateArray(cls, array.size).toStructure();
            int itemSize = RuntimeClass.isPrimitive(cls) ? cls.itemType.size : Address.sizeOf();
            Address headerSize = Address.align(Address.fromInt(Structure.sizeOf(RuntimeArray.class)), itemSize);
            size = itemSize * array.size + headerSize.toInt();
        }
        if (size > skip) {
            Address.moveMemoryBlock(self.toAddress().add(skip), copy.toAddress().add(skip), size - skip);
        }
        return copy;
    }

    @Rename("notify")
    public final void notify0() {
        if (!holdsLock(this)) {
            throw new TIllegalMonitorStateException();
        }
        var listener = monitor.firstNotifyListener;
        if (listener != null) {
            removeNotifyListener(this, listener);
            EventQueue.offer(listener);
        }
    }

    @Rename("notifyAll")
    public final void notifyAll0() {
        if (!holdsLock(this)) {
            throw new TIllegalMonitorStateException();
        }
        var listener = monitor.firstNotifyListener;
        monitor.firstNotifyListener = null;
        monitor.lastNotifyListener = null;
        while (listener != null) {
            var next = listener.next;
            listener.prev = null;
            listener.next = null;
            listener.queued = false;
            EventQueue.offer(listener);
            listener = next;
        }
    }

    @Rename("wait")
    public final void wait0(long timeout) throws TInterruptedException {
        try {
            wait(timeout, 0);
        } catch (InterruptedException ex) {
            throw new TInterruptedException();
        }
    }

    @Rename("wait")
    private void wait0(long timeout, int nanos) throws TInterruptedException {
        if (!holdsLock(this)) {
            throw new TIllegalMonitorStateException();
        }
        waitImpl(timeout, nanos);
    }

    @Async
    private native void waitImpl(long timeout, int nanos) throws TInterruptedException;

    final void waitImpl(long timeout, int nanos, AsyncCallback<Void> callback) {
        Monitor monitor = this.monitor;
        var listener = new NotifyListener(this, callback, monitor.count);
        addNotifyListener(this, listener);
        TThread.currentThread().interruptHandler = listener;
        if (timeout > 0 || nanos > 0) {
            int timeoutToSchedule = timeout >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) timeout;
            listener.timerId = EventQueue.offer(listener, timeoutToSchedule + System.currentTimeMillis());
        }
        monitorExit(this, monitor.count);
    }

    // Listener management lives in Object's own methods, since the Wasm backends rewrite access
    // to the monitor field only there.
    private static void addNotifyListener(TObject o, NotifyListener listener) {
        Monitor monitor = o.monitor;
        listener.prev = monitor.lastNotifyListener;
        if (monitor.lastNotifyListener != null) {
            monitor.lastNotifyListener.next = listener;
        } else {
            monitor.firstNotifyListener = listener;
        }
        monitor.lastNotifyListener = listener;
        listener.queued = true;
    }

    private static void removeNotifyListener(TObject o, NotifyListener listener) {
        if (!listener.queued) {
            return;
        }
        Monitor monitor = o.monitor;
        if (listener.prev != null) {
            listener.prev.next = listener.next;
        } else {
            monitor.firstNotifyListener = listener.next;
        }
        if (listener.next != null) {
            listener.next.prev = listener.prev;
        } else {
            monitor.lastNotifyListener = listener.prev;
        }
        listener.prev = null;
        listener.next = null;
        listener.queued = false;
    }

    // A waiting thread's entry in its monitor's wait queue. A wait that ends (by notify, by timeout or by interrupt)
    // leaves the queue right away. Only a wait woken by notify ends later, when the event that notify scheduled runs,
    // so the timeout or an interrupt can still come first; performed makes only the first of them resume the thread.
    static class NotifyListener implements EventQueue.Event, TThreadInterruptHandler {
        final TObject obj;
        final AsyncCallback<Void> callback;
        final TThread currentThread = TThread.currentThread();
        NotifyListener prev;
        NotifyListener next;
        boolean queued;
        int timerId = -1;
        boolean performed;
        int lockCount;

        NotifyListener(TObject obj, AsyncCallback<Void> callback, int lockCount) {
            this.obj = obj;
            this.callback = callback;
            this.lockCount = lockCount;
        }

        @Override
        public void run() {
            if (performed) {
                return;
            }
            performed = true;
            if (timerId >= 0) {
                EventQueue.kill(timerId);
                timerId = -1;
            }
            removeNotifyListener(obj, this);
            TThread.setCurrentThread(currentThread);
            monitorEnterWait(obj, lockCount, callback);
        }

        @Override
        public void interrupted() {
            if (performed) {
                return;
            }
            performed = true;
            if (timerId >= 0) {
                EventQueue.kill(timerId);
                timerId = -1;
            }
            removeNotifyListener(obj, this);
            // As in the JDK, wait() holds the monitor again when it throws InterruptedException.
            EventQueue.offer(this::reacquireThenFail);
        }

        private void reacquireThenFail() {
            TThread.setCurrentThread(currentThread);
            monitorEnterWait(obj, lockCount, new AsyncCallback<>() {
                @Override
                public void complete(Void result) {
                    // As in the JDK, throwing InterruptedException clears the thread's interrupt status.
                    TThread.interrupted();
                    callback.error(new TInterruptedException());
                }

                @Override
                public void error(Throwable e) {
                    callback.error(e);
                }
            });
        }
    }

    @Rename("wait")
    public final void wait0() throws TInterruptedException {
        try {
            wait(0L);
        } catch (InterruptedException ex) {
            throw new TInterruptedException();
        }
    }

    @Override
    protected void finalize() throws TThrowable {
    }

    // Real OS threads (C target built with threads enabled): ThreadsTransformer redirects monitorEnterSync,
    // monitorExitSync, wait, notify, notifyAll and identity to the methods below. All monitor state is guarded by
    // the runtime's sync lock; a thread that must wait parks on its own condition. Monitors are never deleted,
    // so an object's header changes only from "nothing" to an identity hash or a monitor, under that lock.

    static void monitorEnterSyncThreaded(TObject o) {
        var me = TThread.currentThread();
        Threads.lockSync();
        var monitor = (ThreadedMonitor) o.monitor;
        if (monitor == null) {
            monitor = createMonitorThreaded(o);
        }
        if (monitor.owner == me) {
            monitor.count++;
        } else {
            acquireThreaded(monitor, me, 1);
        }
        Threads.unlockSync();
    }

    static void monitorExitSyncThreaded(TObject o) {
        var me = TThread.currentThread();
        Threads.lockSync();
        var monitor = (ThreadedMonitor) o.monitor;
        if (monitor == null || monitor.owner != me) {
            Threads.unlockSync();
            throw new TIllegalMonitorStateException();
        }
        if (--monitor.count == 0) {
            monitor.owner = null;
            wakeEntryThreaded(monitor);
        }
        Threads.unlockSync();
    }

    private static ThreadedMonitor createMonitorThreaded(TObject o) {
        var monitor = new ThreadedMonitor();
        monitor.owner = null;
        monitor.id = readIdentitySlot(o);
        o.monitor = monitor;
        return monitor;
    }

    private static void acquireThreaded(ThreadedMonitor monitor, TThread me, int count) {
        while (monitor.owner != null) {
            me.nextWaiter = null;
            if (monitor.entryTail == null) {
                monitor.entryHead = me;
            } else {
                monitor.entryTail.nextWaiter = me;
            }
            monitor.entryTail = me;
            me.queued = true;
            while (me.queued) {
                Threads.waitSync(0);
            }
        }
        monitor.owner = me;
        monitor.count = count;
    }

    private static void wakeEntryThreaded(ThreadedMonitor monitor) {
        var next = monitor.entryHead;
        if (next != null) {
            monitor.entryHead = next.nextWaiter;
            if (monitor.entryHead == null) {
                monitor.entryTail = null;
            }
            next.nextWaiter = null;
            next.queued = false;
            Threads.signal(next.nativeRecord);
        }
    }

    final void waitThreaded(long timeout, int nanos) throws TInterruptedException {
        var me = TThread.currentThread();
        Threads.lockSync();
        var monitor = (ThreadedMonitor) this.monitor;
        if (monitor == null || monitor.owner != me) {
            Threads.unlockSync();
            throw new TIllegalMonitorStateException();
        }
        if (me.clearInterruptedThreaded()) {
            Threads.unlockSync();
            throw new TInterruptedException();
        }
        int count = monitor.count;
        monitor.owner = null;
        monitor.count = 0;
        wakeEntryThreaded(monitor);

        me.nextWaiter = null;
        if (monitor.waitTail == null) {
            monitor.waitHead = me;
        } else {
            monitor.waitTail.nextWaiter = me;
        }
        monitor.waitTail = me;
        me.queued = true;
        long deadline = timeout > 0 || nanos > 0 ? System.currentTimeMillis() + timeout + (nanos > 0 ? 1 : 0) : 0;
        while (me.queued && !me.isInterrupted()) {
            if (deadline == 0) {
                Threads.waitSync(0);
            } else {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    break;
                }
                Threads.waitSync(remaining);
            }
        }
        if (me.queued) {
            removeWaiterThreaded(monitor, me);
        }
        acquireThreaded(monitor, me, count);
        boolean interrupted = me.clearInterruptedThreaded();
        Threads.unlockSync();
        if (interrupted) {
            throw new TInterruptedException();
        }
    }

    private static void removeWaiterThreaded(ThreadedMonitor monitor, TThread thread) {
        TThread previous = null;
        for (var current = monitor.waitHead; current != null; current = current.nextWaiter) {
            if (current == thread) {
                if (previous == null) {
                    monitor.waitHead = current.nextWaiter;
                } else {
                    previous.nextWaiter = current.nextWaiter;
                }
                if (monitor.waitTail == current) {
                    monitor.waitTail = previous;
                }
                break;
            }
            previous = current;
        }
        thread.nextWaiter = null;
        thread.queued = false;
    }

    public final void notifyThreaded() {
        notifyThreaded(false);
    }

    public final void notifyAllThreaded() {
        notifyThreaded(true);
    }

    private void notifyThreaded(boolean all) {
        var me = TThread.currentThread();
        Threads.lockSync();
        var monitor = (ThreadedMonitor) this.monitor;
        if (monitor == null || monitor.owner != me) {
            Threads.unlockSync();
            throw new TIllegalMonitorStateException();
        }
        do {
            var waiter = monitor.waitHead;
            if (waiter == null) {
                break;
            }
            monitor.waitHead = waiter.nextWaiter;
            if (monitor.waitHead == null) {
                monitor.waitTail = null;
            }
            waiter.nextWaiter = null;
            waiter.queued = false;
            Threads.signal(waiter.nativeRecord);
        } while (all);
        Threads.unlockSync();
    }

    final int identityThreaded() {
        int slot = readIdentitySlot(this);
        if (slot != 0 && (slot & 0x80000000) == 0) {
            return slot;
        }
        Threads.lockSync();
        int result;
        var monitor = (ThreadedMonitor) this.monitor;
        if (monitor == null) {
            result = readIdentitySlot(this);
            if (result == 0) {
                result = Threads.nextIdentity();
                setHashCodeLowLevel(this, result);
            }
        } else {
            if (monitor.id == 0) {
                monitor.id = Threads.nextIdentity();
            }
            result = monitor.id;
        }
        Threads.unlockSync();
        return result;
    }

    @DelegateTo("readIdentitySlotLowLevel")
    @Unmanaged
    private static native int readIdentitySlot(TObject obj);

    @Unmanaged
    private static int readIdentitySlotLowLevel(RuntimeObject obj) {
        return Threads.loadInt(obj.toAddress().add(4));
    }

    static class ThreadedMonitor extends Monitor {
        TThread entryHead;
        TThread entryTail;
        TThread waitHead;
        TThread waitTail;
    }
}
