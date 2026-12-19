package emu.grasscutter.tools.protocol;

import com.google.protobuf.Internal;
import java.io.Serializable;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;

public final class SerializableProtobufList<E extends Serializable>
        extends AbstractList<E> implements Internal.ProtobufList<E>, Serializable {
    private static final long serialVersionUID = 1L;

    private ArrayList<E> delegate;
    private boolean modifiable;

    private SerializableProtobufList(ArrayList<E> delegate, boolean modifiable) {
        this.delegate = delegate;
        this.modifiable = modifiable;
    }

    public static <E extends Serializable> SerializableProtobufList<E> emptyList(Class<E> elementType) {
        return new SerializableProtobufList<>(new ArrayList<>(), true);
    }

    public static SerializableProtobufList<Integer> emptyIntList() {
        return new SerializableProtobufList<>(new ArrayList<>(), true);
    }

    public static SerializableProtobufList<Long> emptyLongList() {
        return new SerializableProtobufList<>(new ArrayList<>(), true);
    }

    public static SerializableProtobufList<Float> emptyFloatList() {
        return new SerializableProtobufList<>(new ArrayList<>(), true);
    }

    public static SerializableProtobufList<Double> emptyDoubleList() {
        return new SerializableProtobufList<>(new ArrayList<>(), true);
    }

    public static SerializableProtobufList<Boolean> emptyBooleanList() {
        return new SerializableProtobufList<>(new ArrayList<>(), true);
    }

    public static SerializableProtobufList<String> emptyStringList() {
        return new SerializableProtobufList<>(new ArrayList<>(), true);
    }

    public static <E extends Serializable> SerializableProtobufList<E> from(
            Internal.ProtobufList<E> source) {
        var copy = new ArrayList<E>(source.size());
        copy.addAll(source);
        return new SerializableProtobufList<>(copy, true);
    }

    public static <E extends Serializable> SerializableProtobufList<E> makeMutableCopy(
            Internal.ProtobufList<E> source) {
        return from(source);
    }

    public static <E extends Serializable> SerializableProtobufList<E> makeMutableCopy(
            Internal.ProtobufList<E> source, int capacity) {
        var copy = new SerializableProtobufList<E>(
                new ArrayList<>(Math.max(capacity, source.size())),
                true);
        copy.addAll(source);
        return copy;
    }

    public static <E extends Serializable> SerializableProtobufList<E> concatenate(
            Internal.ProtobufList<E> first, Iterable<? extends E> second) {
        var copy = new SerializableProtobufList<E>(
                new ArrayList<>(first.size()),
                true);
        copy.addAll(first);
        for (var element : second) {
            copy.add(element);
        }
        return copy;
    }

    @Override
    public E get(int index) {
        return delegate.get(index);
    }

    @Override
    public int size() {
        return delegate.size();
    }

    @Override
    public E set(int index, E element) {
        ensureModifiable();
        return delegate.set(index, element);
    }

    @Override
    public void add(int index, E element) {
        ensureModifiable();
        delegate.add(index, element);
    }

    @Override
    public E remove(int index) {
        ensureModifiable();
        return delegate.remove(index);
    }

    @Override
    public boolean remove(Object element) {
        ensureModifiable();
        return delegate.remove(element);
    }

    @Override
    public boolean removeAll(Collection<?> elements) {
        ensureModifiable();
        return delegate.removeAll(elements);
    }

    @Override
    public boolean retainAll(Collection<?> elements) {
        ensureModifiable();
        return delegate.retainAll(elements);
    }

    @Override
    public void clear() {
        ensureModifiable();
        delegate.clear();
    }

    public int getInt(int index) {
        return (Integer) delegate.get(index);
    }

    public void setInt(int index, int value) {
        set(index, (E) Integer.valueOf(value));
    }

    public void addInt(int value) {
        add((E) Integer.valueOf(value));
    }

    public long getLong(int index) {
        return (Long) delegate.get(index);
    }

    public void setLong(int index, long value) {
        set(index, (E) Long.valueOf(value));
    }

    public void addLong(long value) {
        add((E) Long.valueOf(value));
    }

    public float getFloat(int index) {
        return (Float) delegate.get(index);
    }

    public void setFloat(int index, float value) {
        set(index, (E) Float.valueOf(value));
    }

    public void addFloat(float value) {
        add((E) Float.valueOf(value));
    }

    public double getDouble(int index) {
        return (Double) delegate.get(index);
    }

    public void setDouble(int index, double value) {
        set(index, (E) Double.valueOf(value));
    }

    public void addDouble(double value) {
        add((E) Double.valueOf(value));
    }

    public boolean getBoolean(int index) {
        return (Boolean) delegate.get(index);
    }

    public void setBoolean(int index, boolean value) {
        set(index, (E) Boolean.valueOf(value));
    }

    public void addBoolean(boolean value) {
        add((E) Boolean.valueOf(value));
    }

    @Override
    public void makeImmutable() {
        modifiable = false;
    }

    @Override
    public boolean isModifiable() {
        return modifiable;
    }

    @Override
    public Internal.ProtobufList<E> mutableCopyWithCapacity(int capacity) {
        var copy = new ArrayList<E>(Math.max(capacity, 0));
        copy.addAll(delegate);
        return new SerializableProtobufList<>(copy, true);
    }

    private void ensureModifiable() {
        if (!modifiable) {
            throw new UnsupportedOperationException("Cannot modify an immutable protobuf list");
        }
    }
}
