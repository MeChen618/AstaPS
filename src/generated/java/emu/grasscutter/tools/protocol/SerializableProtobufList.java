package emu.grasscutter.tools.protocol;

import com.google.protobuf.Internal;
import java.io.Serializable;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Objects;

/** Serializable protobuf repeated-field storage that preserves copy-on-write behavior. */
public class SerializableProtobufList<E extends Serializable>
        extends AbstractList<E> implements Internal.ProtobufList<E>, Serializable {
    private static final long serialVersionUID = 1L;

    private final ArrayList<E> delegate;
    private boolean modifiable;

    protected SerializableProtobufList(ArrayList<E> delegate, boolean modifiable) {
        this.delegate = delegate;
        this.modifiable = modifiable;
    }

    public static <E extends Serializable> SerializableProtobufList<E> emptyList(
            Class<E> elementType) {
        return new SerializableProtobufList<>(new ArrayList<>(), false);
    }

    public static SerializableIntList emptyIntList() {
        return new SerializableIntList(new ArrayList<>(), false);
    }

    public static SerializableLongList emptyLongList() {
        return new SerializableLongList(new ArrayList<>(), false);
    }

    public static SerializableFloatList emptyFloatList() {
        return new SerializableFloatList(new ArrayList<>(), false);
    }

    public static SerializableDoubleList emptyDoubleList() {
        return new SerializableDoubleList(new ArrayList<>(), false);
    }

    public static SerializableBooleanList emptyBooleanList() {
        return new SerializableBooleanList(new ArrayList<>(), false);
    }

    public static SerializableProtobufList<String> emptyStringList() {
        return new SerializableProtobufList<>(new ArrayList<>(), false);
    }

    public static <E extends Serializable> SerializableProtobufList<E> from(
            Internal.ProtobufList<E> source) {
        var copy = new ArrayList<E>(source.size());
        copy.addAll(source);
        return new SerializableProtobufList<>(copy, true);
    }

    public static <E extends Serializable> SerializableProtobufList<E> makeImmutableCopy(
            Internal.ProtobufList<E> source) {
        var copy = new ArrayList<E>(source.size());
        copy.addAll(source);
        return new SerializableProtobufList<>(copy, false);
    }

    public static <E extends Serializable> SerializableProtobufList<E> fromImmutable(
            Internal.ProtobufList<E> source) {
        return makeImmutableCopy(source);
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
            copy.add(Objects.requireNonNull(element));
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

    public static SerializableIntList makeMutableCopy(Internal.IntList source, int capacity) {
        var copy = new ArrayList<Integer>(Math.max(capacity, source.size()));
        copy.addAll(source);
        return new SerializableIntList(copy, true);
    }

    public static SerializableLongList makeMutableCopy(Internal.LongList source, int capacity) {
        var copy = new ArrayList<Long>(Math.max(capacity, source.size()));
        copy.addAll(source);
        return new SerializableLongList(copy, true);
    }

    public static SerializableFloatList makeMutableCopy(Internal.FloatList source, int capacity) {
        var copy = new ArrayList<Float>(Math.max(capacity, source.size()));
        copy.addAll(source);
        return new SerializableFloatList(copy, true);
    }

    public static SerializableDoubleList makeMutableCopy(Internal.DoubleList source, int capacity) {
        var copy = new ArrayList<Double>(Math.max(capacity, source.size()));
        copy.addAll(source);
        return new SerializableDoubleList(copy, true);
    }

    public static SerializableBooleanList makeMutableCopy(
            Internal.BooleanList source, int capacity) {
        var copy = new ArrayList<Boolean>(Math.max(capacity, source.size()));
        copy.addAll(source);
        return new SerializableBooleanList(copy, true);
    }

    private void ensureModifiable() {
        if (!modifiable) {
            throw new UnsupportedOperationException("Cannot modify an immutable protobuf list");
        }
    }
}
