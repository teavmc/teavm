/*
 *  Copyright 2026 teavmc contributors.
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
package org.teavm.junit;

import run.endive.runtime.Instance;
import run.endive.runtime.Memory;
import run.endive.wasm.types.DataSegment;

/**
 * teavmc: Wasm linear memory that hands everything except loads and stores to another memory (for
 * {@link GuardedMemory}).
 */
@SuppressWarnings("removal")
abstract class ForwardingMemory implements Memory {
    final Memory memory;

    ForwardingMemory(Memory memory) {
        this.memory = memory;
    }

    @Override
    public int pages() {
        return memory.pages();
    }

    @Override
    public int initialPages() {
        return memory.initialPages();
    }

    @Override
    public int maximumPages() {
        return memory.maximumPages();
    }

    @Override
    public int grow(int pages) {
        return memory.grow(pages);
    }

    @Override
    public boolean shared() {
        return memory.shared();
    }

    @Override
    public void initialize(Instance instance, DataSegment[] segments) {
        memory.initialize(instance, segments);
    }

    @Override
    public void initPassiveSegment(int segment, int destination, int offset, int length) {
        memory.initPassiveSegment(segment, destination, offset, length);
    }

    @Override
    public void drop(int segment) {
        memory.drop(segment);
    }

    @Override
    public void zero() {
        memory.zero();
    }

    @Override
    public Object lock(int address) {
        return memory.lock(address);
    }

    @Override
    public int notify(int address, int count) {
        return memory.notify(address, count);
    }

    @Override
    public int waitOn(int address, int expected, long timeout) {
        return memory.waitOn(address, expected, timeout);
    }

    @Override
    public int waitOn(int address, long expected, long timeout) {
        return memory.waitOn(address, expected, timeout);
    }
}
