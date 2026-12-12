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

import run.endive.runtime.Memory;

/**
 * teavmc: Wasm linear memory that asks {@link WasmHeapGuard} before every load and store. Endive's interpreter and
 * its compiled code call different methods (readI32 against readInt), so every read and write is overridden.
 */
final class GuardedMemory extends ForwardingMemory {
    private final WasmHeapGuard guard;

    GuardedMemory(Memory memory, WasmHeapGuard guard) {
        super(memory);
        this.guard = guard;
    }

    private void read(int address, int length) {
        guard.check(address, length, false);
    }

    private void write(int address, int length) {
        guard.check(address, length, true);
    }

    @Override
    public byte read(int address) {
        read(address, 1);
        return memory.read(address);
    }

    @Override
    public byte[] readBytes(int address, int length) {
        read(address, length);
        return memory.readBytes(address, length);
    }

    @Override
    public short readShort(int address) {
        read(address, 2);
        return memory.readShort(address);
    }

    @Override
    public int readInt(int address) {
        read(address, 4);
        return memory.readInt(address);
    }

    @Override
    public long readLong(int address) {
        read(address, 8);
        return memory.readLong(address);
    }

    @Override
    public float readFloat(int address) {
        read(address, 4);
        return memory.readFloat(address);
    }

    @Override
    public double readDouble(int address) {
        read(address, 8);
        return memory.readDouble(address);
    }

    @Override
    public long readF32(int address) {
        read(address, 4);
        return memory.readF32(address);
    }

    @Override
    public long readF64(int address) {
        read(address, 8);
        return memory.readF64(address);
    }

    @Override
    public long readU16(int address) {
        read(address, 2);
        return memory.readU16(address);
    }

    @Override
    public long readI8(int address) {
        read(address, 1);
        return memory.readI8(address);
    }

    @Override
    public long readU8(int address) {
        read(address, 1);
        return memory.readU8(address);
    }

    @Override
    public long readI16(int address) {
        read(address, 2);
        return memory.readI16(address);
    }

    @Override
    public long readI32(int address) {
        read(address, 4);
        return memory.readI32(address);
    }

    @Override
    public long readU32(int address) {
        read(address, 4);
        return memory.readU32(address);
    }

    @Override
    public long readI64(int address) {
        read(address, 8);
        return memory.readI64(address);
    }

    @Override
    public void write(int address, byte[] data, int offset, int length) {
        write(address, length);
        memory.write(address, data, offset, length);
    }

    @Override
    public void write(int address, byte[] data) {
        write(address, data.length);
        memory.write(address, data);
    }

    @Override
    public void writeByte(int address, byte value) {
        write(address, 1);
        memory.writeByte(address, value);
    }

    @Override
    public void writeShort(int address, short value) {
        write(address, 2);
        memory.writeShort(address, value);
    }

    @Override
    public void writeI32(int address, int value) {
        write(address, 4);
        memory.writeI32(address, value);
    }

    @Override
    public void writeLong(int address, long value) {
        write(address, 8);
        memory.writeLong(address, value);
    }

    @Override
    public void writeF32(int address, float value) {
        write(address, 4);
        memory.writeF32(address, value);
    }

    @Override
    public void writeF64(int address, double value) {
        write(address, 8);
        memory.writeF64(address, value);
    }

    @Override
    public void fill(byte value, int from, int to) {
        write(from, to - from);
        memory.fill(value, from, to);
    }

    @Override
    public void copy(int destination, int source, int length) {
        read(source, length);
        write(destination, length);
        memory.copy(destination, source, length);
    }
}
