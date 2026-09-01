package com.openstreamingtools.backend.services.stagelinq;

import lombok.Getter;
import lombok.Setter;


public class TimeSyncService {

    public static final int TIME_SYNC_QUERY = 1;
    public static final int TIME_SYNC_RESPONSE = 2;
    public static final int AVERAGE_OFFSET_SAMPLE_SIZE = 100;


    @Setter
    private static long localTime;
    @Getter
    @Setter
    private static long remoteTime;
    @Getter
    @Setter
    private static long[] timeOffsets;
    @Setter
    @Getter
    private static float averageOffset;


    public static long getLocalTime() {
        return System.currentTimeMillis();
    }

}