<script setup lang="ts">
import { Client } from '@stomp/stompjs'
import { provide, inject } from 'vue'
import { UnitStore } from '@/stores/UnitStore'
import { ChatStore, type MessageFragment } from '@/stores/ChatStore'
import type { SongData } from '@/types/SongData'
import type { ChannelVolumeData } from '@/types/ChannelVolumeData'
import type { Unit } from './types/Unit'
import { TrackStore } from './stores/TrackStore'
import { SettingsStore } from '@/stores/SettingsStore'
import type { Axios } from 'axios'
import type {
  TwitchSessionWelcome,
  TwitchChatMessage,
  TwitchChatCommand,
  TwitchChannelPointsRedemption,
  TwitchConnectionStatus,
  TwitchError,
} from '@/types/twitch'
import { FollowerStore } from '@/stores/FollowerStore'
const unitStore = UnitStore()
const trackStore = TrackStore()
const settingsStore = SettingsStore()
const chatStore = ChatStore()
const axios: Axios = inject('axios') as Axios
const followerStore = FollowerStore()

const ostClient = new Client({
  brokerURL: 'ws://localhost:8080/api/websocket',
  onConnect: () => {
    ostClient.subscribe('/api/websocketData', (message) => {
      const msg = JSON.parse(message.body)
      unitStore.stagelinQmessages.push(message.body)

      switch (msg.type) {
        case 'SONG_DATA':
          const songData: SongData = {
            deckNum: msg.deckNumber,
            trackTitle: msg.trackTitle,
            artistName: msg.artistName,
          }
          unitStore.updateSongData(songData)
          if (msg.key > 0){
            trackStore.currentKey = msg.key
          }
          break
        case 'CHANNEL_VOLUME_DATA':
          const volumeData: ChannelVolumeData = {
            deckNum: msg.deckNumber,
            volume: msg.volume,
          }
          unitStore.updateVolumeData(volumeData)
          break
        case "STAGELINQ_DISCOVERY_MESSAGE":
          ostClient.publish({destination:'/app/getUnit', body: JSON.stringify(msg.deviceID)})
          break
        case "UNIT_DATA":
          const unit : Unit = {
              type: msg.unit.type,
              longName: msg.unit.longName,
              version: msg.unit.version,
              deckCount: msg.unit.deckCount
          }
          unitStore.updateUnit(unit)
          break
      }
    })

    // Subscribe to Twitch events from the backend WebSocket
    ostClient.subscribe('/api/websocketData/twitch/session', (message: any) => {
      handleSessionWelcome(JSON.parse(message.body))
    })

    ostClient.subscribe('/api/websocketData/twitch/chat', (message: any) => {
      handleChatMessage(JSON.parse(message.body))
    })

    ostClient.subscribe('/api/websocketData/twitch/chat/command', (message: any) => {
      handleChatCommand(JSON.parse(message.body))
    })

    ostClient.subscribe('/api/websocketData/twitch/points', (message: any) => {
      handlePointsRedemption(JSON.parse(message.body))
    })

    ostClient.subscribe('/api/websocketData/twitch/status', (message: any) => {
      handleStatusUpdate(JSON.parse(message.body))
    })

    ostClient.subscribe('/api/websocketData/twitch/error', (message: any) => {
      handleError(JSON.parse(message.body))
    })

    ostClient.subscribe('/api/websocketData/twitch/subscription', (message: any) => {
      handleSubscriptionStatus(JSON.parse(message.body))
    })

    ostClient.subscribe('/api/websocketData/twitch/follow', (message: any) => {
      handleFollowerEvent(JSON.parse(message.body))
    })

    ostClient.publish({ destination: '/app/startup', body: 'Frontend running.' })
  },
})
ostClient.activate()

// Provide the WebSocket client to all child components
provide('ostWebSocketClient', ostClient)

// Twitch event handlers
function handleSessionWelcome(message: TwitchSessionWelcome) {
  settingsStore.twitchResponse = 'Session established: ' + message.sessionId
}

function handleChatMessage(message: TwitchChatMessage) {
  try {
    const event = message.event
    if (!event) return

    const chatterName = event.chatter_user_name || event.chatter_user_login || 'Unknown'
    const chatterColor = event.chatter_user_color || undefined

    // Parse message fragments for emotes
    let fragments: MessageFragment[] = []
    if (event.message?.fragments && event.message.fragments.length > 0) {
      fragments = event.message.fragments.map(fragment => ({
        type: fragment.type as 'text' | 'emote',
        content: fragment.text,
        emoteId: fragment.emote?.id
      }))
    } else {
      // Fallback to plain text if no fragments
      const messageText = event.message?.text || ''
      fragments = [{ type: 'text', content: messageText }]
    }

    // Add to ChatStore for dashboard display
    chatStore.addMessage(chatterName, fragments, chatterColor)
  } catch (error) {
    console.error('Error handling chat message:', error)
  }
}

function handleChatCommand(message: TwitchChatCommand) {
  try {

    switch (message.command) {
      case 'recommend':
        handleRecommendCommand(message.event)
        break
      case 'shoutout':
        handleShoutoutCommand(message.event)
        break
      default:
        console.warn('Unknown chat command:', message.command)
    }
  } catch (error) {
    console.error('Error handling chat command:', error)
  }
}

function handleRecommendCommand(event: any) {
  try {
    // Get recommendation in current key
    axios.get('api/getInKeyRecommendation/' + trackStore.currentKey, {
      headers: {
        'Content-Type': 'application/json',
      },
    }).catch(function (error) {
      console.error('Error getting recommendation:', error)
    })
  } catch (error) {
    console.error('Error handling recommend command:', error)
  }
}

function handleShoutoutCommand(event: any) {
  try {
    // Shoutout is handled entirely on backend via TwitchUtils.sendToChat()
    // Frontend just logs or displays confirmation if needed
  } catch (error) {
    console.error('Error handling shoutout command:', error)
  }
}

function handlePointsRedemption(message: TwitchChannelPointsRedemption) {
  try {
    // Handle custom reward redemptions here
  } catch (error) {
    console.error('Error handling points redemption:', error)
  }
}

function handleStatusUpdate(message: TwitchConnectionStatus) {
  settingsStore.twitchResponse = 'Connection status: ' + message.status
}

function handleError(message: TwitchError) {
  console.error('Twitch error:', message.error)
  settingsStore.twitchResponse = 'Error: ' + message.error
}

function handleSubscriptionStatus(message: any) {
  try {
    const subscriptionType = message.subscriptionType
    const status = message.status

    switch (subscriptionType) {
      case 'BOT_chat':
        settingsStore.botChatSubscriptionStatus = status
        break
      case 'BROADCASTER_custom_rewards':
        settingsStore.broadcasterCustomRewardsSubscriptionStatus = status
        break
      case 'BROADCASTER_automatic_rewards':
        settingsStore.broadcasterAutomaticRewardsSubscriptionStatus = status
        break
      case 'BROADCASTER_stream_online':
        settingsStore.broadcasterStreamOnlineSubscriptionStatus = status
        break
      case 'BROADCASTER_stream_offline':
        settingsStore.broadcasterStreamOfflineSubscriptionStatus = status
        break
      default:
        console.warn('Unknown subscription type:', subscriptionType)
    }
  } catch (error) {
    console.error('Error handling subscription status:', error)
  }
}

function handleFollowerEvent(message: any) {
  try {
    const event = message.event
    if (!event) return

    const username = event.user_name || event.user_login || 'Unknown'
    const displayName = event.user_name || username
    const followedAt = new Date(event.followed_at || Date.now())

    followerStore.addFollower(username, displayName, followedAt)
  } catch (error) {
    console.error('Error handling follower event:', error)
  }
}
</script>

<template>
  <main>
    <RouterView />
  </main>
</template>
