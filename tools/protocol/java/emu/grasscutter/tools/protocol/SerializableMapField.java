package emu.grasscutter.tools.protocol;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

public final class SerializableMapField<K extends Serializable, V extends Serializable>
        implements Serializable {
    private static final long serialVersionUID = 1L;

    private LinkedHashMap<K, V> map;
    private boolean mutable;

    private SerializableMapField(LinkedHashMap<K, V> map, boolean mutable) {
        this.map = map;
        this.mutable = mutable;
    }

    public static <K extends Serializable, V extends Serializable> SerializableMapField<K, V>
            emptyMapField(Object defaultEntry) {
        return new SerializableMapField<>(new LinkedHashMap<>(), false);
    }

    public static <K extends Serializable, V extends Serializable> SerializableMapField<K, V>
            newMapField(Object defaultEntry) {
        return new SerializableMapField<>(new LinkedHashMap<>(), true);
    }

    public Map<K, V> getMap() {
        return map;
    }

    public Map<K, V> getMutableMap() {
        ensureMutable();
        return map;
    }

    public void mergeFrom(SerializableMapField<K, V> other) {
        ensureMutable();
        map.putAll(other.map);
    }

    public void clear() {
        ensureMutable();
        map.clear();
    }

    public void makeImmutable() {
        mutable = false;
    }

    public boolean isMutable() {
        return mutable;
    }

    public void ensureMutable() {
        mutable = true;
    }

    public boolean isEmpty() {
        return map.isEmpty();
    }

    public SerializableMapField<K, V> copy() {
        var copy = new LinkedHashMap<K, V>();
        copy.putAll(map);
        return new SerializableMapField<>(copy, true);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof SerializableMapField<?, ?> mapField)) return false;
        return map.equals(mapField.map);
    }

    @Override
    public int hashCode() {
        return map.hashCode();
    }
}
