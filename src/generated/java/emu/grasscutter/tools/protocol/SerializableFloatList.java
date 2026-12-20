package emu.grasscutter.tools.protocol;

import com.google.protobuf.Internal;
import java.io.Serializable;
import java.util.ArrayList;

/** Serializable protobuf storage for repeated float fields. */
public final class SerializableFloatList extends SerializableProtobufList<Float>
        implements Internal.FloatList, Serializable {
    private static final long serialVersionUID = 1L;

    SerializableFloatList(ArrayList<Float> values, boolean modifiable) {
        super(values, modifiable);
    }

    @Override
    public float getFloat(int index) {
        return get(index);
    }

    @Override
    public void addFloat(float value) {
        add(value);
    }

    @Override
    public float setFloat(int index, float value) {
        return set(index, value);
    }

    @Override
    public SerializableFloatList mutableCopyWithCapacity(int capacity) {
        var copy = new ArrayList<Float>(Math.max(capacity, size()));
        copy.addAll(this);
        return new SerializableFloatList(copy, true);
    }
}
