package emu.grasscutter.scripts.data;

import lombok.*;

@ToString
@Setter
public final class SceneInitConfig {
    public int suite;
    public int end_suite;
    public int io_type;
    public int sub_flow_type;
    public int father_quest;
    public boolean rand_suite;
}
