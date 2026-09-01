package com.openstreamingtools.backend.messages.stagelinqmessages;

import com.openstreamingtools.backend.services.stagelinq.TimeSyncService;
import com.openstreamingtools.backend.utils.Utils;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import java.util.Arrays;

@Getter
@Setter
@Slf4j
public class TimeSyncMessage {

    private int messageId;
    private boolean valid = false;
    private TimeSyncData timeSyncData;

    public TimeSyncMessage(){}

    public TimeSyncMessage(int messageId, TimeSyncData timeSyncData) {
        this.messageId = messageId;
        this.timeSyncData = timeSyncData;
    }

    public static byte[] toWireBytes(int id, TimeSyncData timeSyncData){
        try {
            //4 bytes for the complete message length as header, then message length is 4 bytes for the id and 8 bytes for each timestamp
            byte[] messageAsBytes = new byte[4+4+timeSyncData.getTimestamps().length*8];
            byte[] messageLengthAsBytes = Utils.convertIntegerToByteArray(messageAsBytes.length-4);
            System.arraycopy(messageLengthAsBytes, 0, messageAsBytes, 0, 4);
            long[] timestamps = timeSyncData.getTimestamps();
            byte[] idAsBytes = Utils.convertIntegerToByteArray(id);
            System.arraycopy(idAsBytes, 0, messageAsBytes, 4, 4);
            for (int i = 0; i<timestamps.length; i++){
                byte[] tsAsBytes = Utils.convertLongToByteArray(timestamps[i]);
                System.arraycopy(tsAsBytes, 0, messageAsBytes, 4+4+i*8, 8);
            }
            return messageAsBytes;
        } catch (Exception e) {
            log.error("Error converting TimeSyncData to wire bytes: " + e.getMessage());
        }
        return new byte[0];
    }

    public static TimeSyncMessage parseMessage(byte[] message){
        long messageReceiveTime = TimeSyncService.getLocalTime();
        int messageSize = Utils.convertBytesToInt(Arrays.copyOfRange(message, 0, 4));
        if (messageSize == 0 ){
            return new TimeSyncMessage();
        }
        int messageId = Utils.convertBytesToInt(Arrays.copyOfRange(message, 4, 8));
        int timestampCount = (messageSize-4)/8;
        long[] timestamps = new long[timestampCount];
        for (int i = 0; i<timestampCount; i++){
            timestamps[i] = Utils.convertBytesToLong(Arrays.copyOfRange(message, 8+i*8, 8+(i+1)*8));
        }

        return new TimeSyncMessage(messageId, new TimeSyncData(timestamps, messageReceiveTime));
    }
}
