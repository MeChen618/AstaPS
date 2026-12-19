package emu.grasscutter.tools.protocol;

import com.google.protobuf.Internal;
import java.io.Serializable;
import java.util.ArrayList;

/** Serializable protobuf storage for repeated int fields. */
public final class SerializableIntList extends SerializableProtobufList<Integer>
        implements Internal.IntList, Serializable {
    private static final long serialVersionUID = 1L;

    SerializableIntList(ArrayList<Integer> values, boolean modifiable) {
        super(values, modifiable);
    }

    @Override
    public int getInt(int index) {
        return get(index);
    }

    @Override
    public void addInt(int value) {
        add(value);
    }

    @Override
    public int setInt(int index, int value) {
        return set(index, value);
    }

    @Override
    public SerializableIntList mutableCopyWithCapacity(int capacity) {
        var copy = new ArrayList<Integer>(Math.max(capacity, size()));
        copy.addAll(this);
        return new SerializableIntList(copy, true);
    }
}
