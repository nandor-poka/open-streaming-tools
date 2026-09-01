package com.openstreamingtools.backend.messages.stagelinqmessages;


import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class TimeSyncData {
    private boolean valid= false;
    private long[] timestamps;
    private long localTime; // local time when the message was received

    public TimeSyncData(){}

    public TimeSyncData(long[] timestamps, long localTime) {
        valid = true;
        this.timestamps = timestamps;
        this.localTime = localTime;
    }
}
