# Phonebyflux

## Setup

For setup instructions, please see the [Fabric Documentation page](https://docs.fabricmc.net/develop/getting-started/creating-a-project#setting-up) related to the IDE that you are using.

## License

This template is available under the CC0 license. Feel free to learn from it and incorporate it in your own projects.

## Client relay and calls

### Start the relay

The standalone Node.js service is in [`relay-server/`](./relay-server/). It requires Node.js 20 or newer:

```sh
cd relay-server
npm install
export PHONEBYFLUX_RELAY_TOKEN="$(openssl rand -hex 32)"
npm start
```

Set `PHONEBYFLUX_RELAY_TOKEN` as a secret environment variable in your host (Render, Railway, or another Node host) and use the host's TLS endpoint for `wss://`. The service listens on `PORT` (default `8080`) and exposes `GET /health`. It keeps presence, friend relationships, and active calls in memory; it does not persist messages or audio.

The shared token gates access to a private relay group; it does **not** prove a player's Minecraft identity. Only share it with trusted players, since a token holder can claim another username/UUID. The token is stored in the local Phonebyflux config file in plaintext. Do not use this relay as a public multi-tenant service.

### Configure the client

In the phone's **Settings**, enter the relay `wss://` URL and the shared token, then select **Connect**. Unencrypted `ws://` is accepted only for localhost development. The URL, token, and friend list are saved in `config/phonebyflux.json`.

The relay protocol uses one JSON object per WebSocket text message. The client authenticates with `Authorization: Bearer <token>` and sends `hello` (`protocol: 1`, player UUID, username, and display server name), `presence`, `friend_add`, `message`, `call_start`, `call_response`, `call_end`, `call_mute`, `call_pose`, and `call_audio`. The relay replies with `ready`, `friend_status`, `message`, `call_invite`, `call_accepted`, `call_pose`, `call_audio`, `call_end`, or `error`. `call_audio` contains base64-encoded 960-sample signed 16-bit little-endian mono PCM frames at 48 kHz. Video calls send head/body rotation, movement speed and velocity, player pose and hand animations, skin UUID, armor, and codec-serialized held-item stacks on client ticks (typically 20 updates per second). Held-item and armor changes appear in the next pose update. The relay authorizes friends/calls using the relay's shared-token trust boundary.

Microphone frames and player pose/equipment data are sent only during an active call, and only to the configured relay. Connect only to a relay you trust. Phonebyflux does not register Minecraft custom payloads or modify movement packets; this does not guarantee that any particular server permits the mod or its external network traffic.

FaceTime renders remote and local player entities through Minecraft's entity renderer, loads remote skins by profile UUID, and updates pose/equipment from relay frames. Held-item stacks are serialized with Minecraft's item-stack codec, including item data components. This mirrors the visible Minecraft avatar state; it is not a pixel-for-pixel video stream or full remote-world simulation. The optional `phonebyflux:flux_phone` item is a client-registered cosmetic; a vanilla multiplayer server cannot grant it as an inventory item without server-side support. When Z is raised, the client renders the phone in the offhand only when that slot is empty or already contains the phone, without changing the server's inventory or hiding another offhand item.

Run the relay's local protocol tests with `npm test` from `relay-server/`.
