package com.openstreamingtools.backend.messages.stagelinqmessages;

import com.openstreamingtools.backend.dj.stagelinq.MixerState;
import com.openstreamingtools.backend.dj.stagelinq.PlayerState;
import com.openstreamingtools.backend.dj.stagelinq.SimpleState;
import com.openstreamingtools.backend.dj.stagelinq.State;
import com.openstreamingtools.backend.messages.frontend.ChannelVolumeData;
import com.openstreamingtools.backend.messaging.MessageSender;
import com.openstreamingtools.backend.services.stagelinq.StateMapService;
import com.openstreamingtools.backend.utils.Utils;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

@Getter
@Setter
@Slf4j
public class StateData {
    boolean valid = false;
    UUID deviceId; // the uuid of the unit that sent the message
    State state; // name of the state;
    int interval; // the interval associated with the state
    String jsonString; // the json message associated with the state
    String value;
    int deckNum;

    public StateData() {
        valid = false;
    }
    public StateData(State state, String jsonString, int deckNum) {
        this.state = state;
        this.jsonString = jsonString;
        this.deckNum = deckNum;
        valid = true;
    }

    public static StateData parseStateData(byte[] messageBytes){
        try{
            // Check if the message starts with the magic marker
            if (!new String(Arrays.copyOfRange(messageBytes, 0, 4),StandardCharsets.UTF_8)
                .equals(StateMapService.MAGIC_MARKER) ){
                log.warn("Message does not start with magic marker. Ignoring message.");
                    return new StateData();
                }

            int dataType = Utils.convertBytesToInt(Arrays.copyOfRange(messageBytes, 4,8));
            if (! (Utils.convertBytesToInt(Arrays.copyOfRange(messageBytes, 4,8) )==StateMapService.MAGIC_MARKER_JSON)){
                log.warn("Message is doesn't have JSON Magic Marker. Ignoring message.");
                return new StateData();
            }
            int nameLength = Utils.convertBytesToInt(Arrays.copyOfRange(messageBytes, 8,12) );
            String stateDataName = new String(Arrays.copyOfRange(messageBytes, 12, 12+nameLength), StandardCharsets.UTF_16BE);
            String jsonString = new String(Arrays.copyOfRange(messageBytes, 12+nameLength+4, messageBytes.length),StandardCharsets.UTF_16BE);
            State state;
            int decknum = 0; // indicates non deck related state.

            state = PlayerState.getByName(stateDataName);
            if (state == null){
                state = MixerState.getByName(stateDataName);
            }
            if (state.getStateName().contains("/Engine/Deck") && !state.getStateName().equals(PlayerState.EngineDeckCount.getStateName())){
                decknum = Integer.parseInt(
                        state.getStateName().split("/Engine/Deck")[1].split("/")[0]);

            }
            return new StateData(state, jsonString, decknum);
        } catch (Exception e) {
            log.error("Could not parse state data: {}",e.getMessage());
        }
        return new StateData();
    }

    public void process(){
        try{
            State state = getState();
            // /Engine/Deck2/Track/ArtistName, type 0, jsonString: {"string":"Ekko & Sidetrack","type":8}
            if (state.equals(PlayerState.EngineDeck1TrackArtistName)
                    || state.equals(PlayerState.EngineDeck2TrackArtistName)
                    || state.equals(PlayerState.EngineDeck3TrackArtistName)
                    || state.equals(PlayerState.EngineDeck4TrackArtistName)) {
                //jsonString: {"string":"Ekko & Sidetrack","type":8}
                String[] artistNamePrep = getJsonString().split(":")[1].split(",")[0].split("\"");
                if (artistNamePrep.length>0){
                    updateStateIfChanged(getDeckNum(), SimpleState.ARTIST_NAME, artistNamePrep[1]);
                }
            }
            if (state.equals(PlayerState.EngineDeck1TrackCurrentKeyIndex)
                    || state.equals(PlayerState.EngineDeck2TrackCurrentKeyIndex)
                    || state.equals(PlayerState.EngineDeck3TrackCurrentKeyIndex)
                    || state.equals(PlayerState.EngineDeck4TrackCurrentKeyIndex)){
                String keyIndex = getJsonString().split(":")[2].split("}")[0];
                int key = -1;
                if (keyIndex != null){
                    key = Integer.parseInt(keyIndex);
                }
                Object mappedKey = key > -1 ? StateMapService.keyIndexToKeyMapping.get(key) : key;
                updateStateIfChanged(getDeckNum(), SimpleState.KEY, mappedKey);
            }
            //SateMap name /Engine/Deck2/Track/SongName, type 0, jsonString: {"string":"Synchronise","type":8}
            if (state.equals(PlayerState.EngineDeck1TrackSongName)
                    || state.equals(PlayerState.EngineDeck2TrackSongName)
                    || state.equals(PlayerState.EngineDeck3TrackSongName)
                    || state.equals(PlayerState.EngineDeck4TrackSongName)) {
                //jsonString: {"string":"Synchronise","type":8}
                String[] songNamePrep = getJsonString().split(":")[1].split(",")[0].split("\"");
                if (songNamePrep.length>0){
                    updateStateIfChanged(getDeckNum(), SimpleState.SONG_NAME, songNamePrep[1]);
                    StateMapService.updateDeckState(getDeckNum(), SimpleState.SONG_NAME, songNamePrep[1]);
                }
            }
            if (state.equals(PlayerState.EngineDeck1ExternalMixerVolume)
                    || state.equals(PlayerState.EngineDeck2ExternalMixerVolume)
                    || state.equals(PlayerState.EngineDeck3ExternalMixerVolume)
                    || state.equals(PlayerState.EngineDeck4ExternalMixerVolume)) {
                //ExternalMixerVolume N{"type":0,"value":0.012926282361149788}
                int volume = Math.round(Float.parseFloat(
                        getJsonString().split("\"value\":")[1].split("}")[0])*100);
                updateStateIfChanged(getDeckNum(), SimpleState.VOLUME, volume);
                MessageSender.sendMessage(new ChannelVolumeData(getDeckNum(), volume));
                StateMapService.updateDeckState(getDeckNum(), SimpleState.VOLUME, volume);
            }
        } catch (Exception e) {
            log.error("Failed to process state map update for deck {}", getDeckNum(), e);
        }
    }

    private void updateStateIfChanged(int deck, SimpleState state, Object value) {
        Object previous = StateMapService.deckStates.get(deck).get(state);
        if (!Objects.equals(previous, value)) {
            log.debug("Deck {} {} changed from {} to {}", deck, state, previous, value);
            StateMapService.deckStates.get(deck).put(state, value);
        }
    }

    @Override
    public String toString() {
        return "StateData{" +
                "deviceId=" + deviceId +
                ", state=" + state +
                ", interval=" + interval +
                ", jsonString='" + jsonString + '\'' +
                ", value='" + value + '\'' +
                ", deckNum=" + deckNum +
                '}';
    }
}