package emu.grasscutter.tools.protocol;

import com.google.protobuf.Internal;
import java.io.Serializable;
import java.util.ArrayList;

/** Serializable protobuf storage for repeated double fields. */
public final class SerializableDoubleList extends SerializableProtobufList<Double>
        implements Internal.DoubleList, Serializable {
    private static final long serialVersionUID = 1L;

    SerializableDoubleList(ArrayList<Double> values, boolean modifiable) {
        super(values, modifiable);
    }

    @Override
    public double getDouble(int index) {
        return get(index);
    }

    @Override
    public void addDouble(double value) {
        add(value);
    }

    @Override
    public double setDouble(int index, double value) {
        return set(index, value);
    }

    @Override
    public SerializableDoubleList mutableCopyWithCapacity(int capacity) {
        var copy = new ArrayList<Double>(Math.max(capacity, size()));
        copy.addAll(this);
        return new SerializableDoubleList(copy, true);
    }
}
