package emu.grasscutter.tools.protocol;

import com.google.protobuf.Internal;
import java.io.Serializable;
import java.util.ArrayList;

/** Serializable protobuf storage for repeated boolean fields. */
public final class SerializableBooleanList extends SerializableProtobufList<Boolean>
        implements Internal.BooleanList, Serializable {
    private static final long serialVersionUID = 1L;

    SerializableBooleanList(ArrayList<Boolean> values, boolean modifiable) {
        super(values, modifiable);
    }

    @Override
    public boolean getBoolean(int index) {
        return get(index);
    }

    @Override
    public void addBoolean(boolean value) {
        add(value);
    }

    @Override
    public boolean setBoolean(int index, boolean value) {
        return set(index, value);
    }

    @Override
    public SerializableBooleanList mutableCopyWithCapacity(int capacity) {
        var copy = new ArrayList<Boolean>(Math.max(capacity, size()));
        copy.addAll(this);
        return new SerializableBooleanList(copy, true);
    }
}
