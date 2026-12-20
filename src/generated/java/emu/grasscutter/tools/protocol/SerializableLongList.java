package emu.grasscutter.tools.protocol;

import com.google.protobuf.Internal;
import java.io.Serializable;
import java.util.ArrayList;

/** Serializable protobuf storage for repeated long fields. */
public final class SerializableLongList extends SerializableProtobufList<Long>
        implements Internal.LongList, Serializable {
    private static final long serialVersionUID = 1L;

    SerializableLongList(ArrayList<Long> values, boolean modifiable) {
        super(values, modifiable);
    }

    @Override
    public long getLong(int index) {
        return get(index);
    }

    @Override
    public void addLong(long value) {
        add(value);
    }

    @Override
    public long setLong(int index, long value) {
        return set(index, value);
    }

    @Override
    public SerializableLongList mutableCopyWithCapacity(int capacity) {
        var copy = new ArrayList<Long>(Math.max(capacity, size()));
        copy.addAll(this);
        return new SerializableLongList(copy, true);
    }
}
