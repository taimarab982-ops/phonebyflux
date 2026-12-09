"use strict";

const crypto = require("node:crypto");
const http = require("node:http");
const { WebSocket, WebSocketServer } = require("ws");

const MAX_MESSAGE_BYTES = 64 * 1024;
const MAX_CLIENTS = 256;
const MAX_MESSAGES_PER_SECOND = 120;
const MAX_AUDIO_FRAMES_PER_SECOND = 65;
const MAX_BUFFERED_BYTES = 1024 * 1024;
const USERNAME_PATTERN = /^[A-Za-z0-9_]{1,16}$/;
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

function createRelayServer({ token = process.env.PHONEBYFLUX_RELAY_TOKEN, logger = console } = {}) {
	if (typeof token !== "string" || Buffer.byteLength(token, "utf8") < 32) {
		throw new Error("PHONEBYFLUX_RELAY_TOKEN must contain at least 32 bytes");
	}

	const peersBySocket = new Map();
	const peersById = new Map();
	const peersByName = new Map();
	const calls = new Map();

	const server = http.createServer((request, response) => {
		if (request.method === "GET" && request.url === "/health") {
			response.writeHead(200, { "content-type": "application/json", "cache-control": "no-store" });
			response.end(JSON.stringify({ status: "ok", online: peersById.size }));
			return;
		}
		response.writeHead(404, { "content-type": "text/plain", "cache-control": "no-store" });
		response.end("Not found");
	});

	const webSocketServer = new WebSocketServer({
		noServer: true,
		maxPayload: MAX_MESSAGE_BYTES,
		perMessageDeflate: false
	});

	server.on("upgrade", (request, socket, head) => {
		const pathname = new URL(request.url || "/", "http://localhost").pathname;
		if (pathname !== "/") {
			rejectUpgrade(socket, 404, "Not Found");
			return;
		}
		if (!authorized(request.headers.authorization, token)) {
			rejectUpgrade(socket, 401, "Unauthorized");
			return;
		}
		if (peersBySocket.size >= MAX_CLIENTS) {
			rejectUpgrade(socket, 503, "Relay Full");
			return;
		}
		webSocketServer.handleUpgrade(request, socket, head, (webSocket) => {
			webSocketServer.emit("connection", webSocket, request);
		});
	});

	webSocketServer.on("connection", (webSocket) => {
		const peer = {
			socket: webSocket,
			id: null,
			name: null,
			nameKey: null,
			server: "Online",
			friends: new Set(),
			callId: null,
			messageTimes: [],
			audioTimes: []
		};
		peersBySocket.set(webSocket, peer);
		send(peer, { type: "ready", protocol: 1 });
		webSocket.on("message", (data, isBinary) => handleMessage(peer, data, isBinary));
		webSocket.on("close", () => removePeer(peer));
		webSocket.on("error", (error) => logger.warn("WebSocket peer error", error.message));
	});

	function handleMessage(peer, data, isBinary) {
		if (isBinary) {
			rejectPeer(peer, "Binary messages are not supported");
			return;
		}
		if (data.length > MAX_MESSAGE_BYTES) {
			rejectPeer(peer, "Message too large");
			return;
		}
		const now = Date.now();
		peer.messageTimes = peer.messageTimes.filter((time) => now - time < 1000);
		if (peer.messageTimes.length >= MAX_MESSAGES_PER_SECOND) {
			rejectPeer(peer, "Message rate limit exceeded");
			return;
		}
		peer.messageTimes.push(now);

		let message;
		try {
			message = JSON.parse(data.toString("utf8"));
		} catch {
			rejectPeer(peer, "Invalid JSON");
			return;
		}
		if (!message || typeof message !== "object" || Array.isArray(message) || typeof message.type !== "string") {
			rejectPeer(peer, "Invalid message shape");
			return;
		}

		if (message.type === "hello") {
			registerPeer(peer, message);
			return;
		}
		if (!peer.id) {
			rejectPeer(peer, "Send hello before relay messages");
			return;
		}

		switch (message.type) {
			case "presence":
				updatePresence(peer, message);
				break;
			case "friend_add":
				addFriend(peer, message);
				break;
			case "message":
				routeMessage(peer, message);
				break;
			case "call_start":
				startCall(peer, message);
				break;
			case "call_response":
				answerCall(peer, message);
				break;
			case "call_end":
				endCall(peer, message.callId);
				break;
			case "call_mute":
				routeCallMessage(peer, message, "call_mute");
				break;
			case "call_pose":
				routeCallPose(peer, message);
				break;
			case "call_audio":
				routeCallAudio(peer, message);
				break;
			default:
				send(peer, { type: "error", message: "Unsupported message type" });
		}
	}

	function registerPeer(peer, message) {
		const id = typeof message.playerId === "string" ? message.playerId.toLowerCase() : "";
		const name = typeof message.username === "string" ? message.username : "";
		if (!UUID_PATTERN.test(id) || !USERNAME_PATTERN.test(name) || message.protocol !== 1) {
			rejectPeer(peer, "Invalid hello");
			return;
		}
		if (peer.id && (peer.id !== id || peer.name !== name)) {
			rejectPeer(peer, "Identity cannot change during a connection");
			return;
		}
		const oldPeer = peersById.get(id);
		if (oldPeer && oldPeer !== peer) {
			oldPeer.socket.close(4001, "Account connected elsewhere");
		}
		peer.id = id;
		peer.name = name;
		peer.nameKey = name.toLowerCase();
		peer.server = cleanServerName(message.server);
		peersById.set(id, peer);
		peersByName.set(peer.nameKey, peer);
		resolvePendingFriends(peer);
		notifyPresence(peer);
	}

	function updatePresence(peer, message) {
		peer.server = cleanServerName(message.server);
		notifyPresence(peer);
	}

	function addFriend(peer, message) {
		const identifier = cleanIdentifier(message.friend);
		if (!identifier || identifier === peer.id || identifier === peer.nameKey) {
			send(peer, { type: "error", message: "Invalid friend identifier" });
			return;
		}
		peer.friends.add(identifier);
		const friend = findPeer(identifier);
		if (!friend) {
			send(peer, { type: "friend_status", friend: message.friend, online: false, server: "Offline" });
			return;
		}
		peer.friends.add(friend.id);
		peer.friends.add(friend.nameKey);
		friend.friends.add(peer.id);
		friend.friends.add(peer.nameKey);
		sendFriendStatus(peer, friend);
		sendFriendStatus(friend, peer);
	}

	function routeMessage(peer, message) {
		const text = typeof message.text === "string" ? message.text.trim() : "";
		const target = findPeer(message.to);
		if (!text || text.length > 2000 || !target || !isFriend(peer, target)) {
			send(peer, { type: "error", message: "Friend is unavailable or message is invalid" });
			return;
		}
		send(target, { type: "message", from: peer.name, text, timestamp: Date.now() });
	}

	function startCall(peer, message) {
		const callId = typeof message.callId === "string" ? message.callId.toLowerCase() : "";
		const target = findPeer(message.to);
		const mode = message.mode;
		if (!UUID_PATTERN.test(callId) || !target || !isFriend(peer, target) ||
			!["voice", "video"].includes(mode) || peer.callId || target.callId) {
			send(peer, { type: "error", message: "Friend is unavailable or already on a call" });
			return;
		}
		const call = { id: callId, caller: peer, recipient: target, mode, accepted: false, timer: null };
		call.timer = setTimeout(() => closeCall(call, "Call invitation expired"), 45_000);
		call.timer.unref?.();
		peer.callId = callId;
		target.callId = callId;
		calls.set(callId, call);
		send(target, { type: "call_invite", callId, from: peer.name, mode });
	}

	function answerCall(peer, message) {
		const call = getCallForPeer(peer, message.callId);
		if (!call || call.recipient !== peer || call.accepted || typeof message.accept !== "boolean") {
			send(peer, { type: "error", message: "Call invitation is no longer available" });
			return;
		}
		clearTimeout(call.timer);
		if (!message.accept) {
			closeCall(call, "Call declined");
			return;
		}
		call.accepted = true;
		send(call.caller, { type: "call_accepted", callId: call.id, from: call.recipient.name });
	}

	function routeCallPose(peer, message) {
		const call = getCallForPeer(peer, message.callId);
		if (!call || !call.accepted || call.mode !== "video" || !validPose(message)) {
			send(peer, { type: "error", message: "Video call is not active or pose is invalid" });
			return;
		}
		forwardToOther(call, peer, message);
	}

	function routeCallAudio(peer, message) {
		const call = getCallForPeer(peer, message.callId);
		const payload = typeof message.data === "string" ? message.data : "";
		if (!call || !call.accepted || message.format !== "pcm_s16le_48000_mono" ||
			payload.length !== 2560 || !/^[A-Za-z0-9+/]+={0,2}$/.test(payload)) {
			send(peer, { type: "error", message: "Audio call is not active or audio frame is invalid" });
			return;
		}
		const bytes = Buffer.from(payload, "base64");
		if (bytes.length !== 1920) {
			send(peer, { type: "error", message: "Audio frame must contain 960 PCM samples" });
			return;
		}
		const now = Date.now();
		peer.audioTimes = peer.audioTimes.filter((time) => now - time < 1000);
		if (peer.audioTimes.length >= MAX_AUDIO_FRAMES_PER_SECOND) {
			send(peer, { type: "error", message: "Audio frame rate limit exceeded" });
			return;
		}
		peer.audioTimes.push(now);
		forwardToOther(call, peer, message);
	}

	function routeCallMessage(peer, message, type) {
		const call = getCallForPeer(peer, message.callId);
		if (!call || !call.accepted || typeof message.muted !== "boolean") {
			send(peer, { type: "error", message: "Call is not active" });
			return;
		}
		forwardToOther(call, peer, { type, callId: call.id, muted: message.muted });
	}

	function forwardToOther(call, sender, message) {
		const recipient = call.caller === sender ? call.recipient : call.caller;
		send(recipient, message);
	}

	function endCall(peer, callId) {
		const call = getCallForPeer(peer, callId);
		if (call) closeCall(call, "Call ended");
	}

	function closeCall(call, reason) {
		if (calls.get(call.id) !== call) return;
		clearTimeout(call.timer);
		calls.delete(call.id);
		call.caller.callId = null;
		call.recipient.callId = null;
		send(call.caller, { type: "call_end", callId: call.id, reason });
		send(call.recipient, { type: "call_end", callId: call.id, reason });
	}

	function removePeer(peer) {
		peersBySocket.delete(peer.socket);
		if (!peer.id || peersById.get(peer.id) !== peer) return;
		peersById.delete(peer.id);
		if (peersByName.get(peer.nameKey) === peer) peersByName.delete(peer.nameKey);
		if (peer.callId) {
			const call = calls.get(peer.callId);
			if (call) closeCall(call, "Friend disconnected");
		}
		notifyPresence(peer, false);
	}

	function notifyPresence(subject, online = true) {
		for (const recipient of peersById.values()) {
			if (recipient === subject || !isFriend(recipient, subject)) continue;
			sendFriendStatus(recipient, subject, online);
		}
		if (online) resolvePendingFriends(subject);
	}

	function resolvePendingFriends(onlinePeer) {
		for (const peer of peersById.values()) {
			if (peer === onlinePeer) continue;
			if (peer.friends.has(onlinePeer.nameKey) || peer.friends.has(onlinePeer.id)) {
				peer.friends.add(onlinePeer.id);
				peer.friends.add(onlinePeer.nameKey);
				onlinePeer.friends.add(peer.id);
				onlinePeer.friends.add(peer.nameKey);
				sendFriendStatus(peer, onlinePeer);
				sendFriendStatus(onlinePeer, peer);
			}
		}
	}

	function sendFriendStatus(recipient, subject, online = true) {
		send(recipient, {
			type: "friend_status",
			friend: subject.name,
			online,
			server: online ? subject.server : "Offline"
		});
	}

	function isFriend(first, second) {
		return first.friends.has(second.id) || first.friends.has(second.nameKey) ||
			second.friends.has(first.id) || second.friends.has(first.nameKey);
	}

	function findPeer(identifier) {
		const key = cleanIdentifier(identifier);
		if (!key) return null;
		return peersById.get(key) || peersByName.get(key) || null;
	}

	function getCallForPeer(peer, callId) {
		if (typeof callId !== "string" || peer.callId !== callId.toLowerCase()) return null;
		const call = calls.get(peer.callId);
		if (!call || (call.caller !== peer && call.recipient !== peer)) return null;
		return call;
	}

	function validPose(message) {
		return typeof message.uuid === "string" && UUID_PATTERN.test(message.uuid) &&
			typeof message.name === "string" && USERNAME_PATTERN.test(message.name) &&
			Number.isFinite(message.yaw) && Number.isFinite(message.pitch) &&
			message.mainHand && typeof message.mainHand === "object" &&
			message.offHand && typeof message.offHand === "object" &&
			Array.isArray(message.armor) && message.armor.length === 4;
	}

	function send(peer, message) {
		if (peer.socket.readyState !== WebSocket.OPEN) return;
		if (peer.socket.bufferedAmount > MAX_BUFFERED_BYTES) {
			peer.socket.close(1013, "Relay is overloaded");
			return;
		}
		peer.socket.send(JSON.stringify(message), (error) => {
			if (error) logger.warn("Could not send relay frame", error.message);
		});
	}

	function rejectPeer(peer, reason) {
		send(peer, { type: "error", message: reason });
		peer.socket.close(1008, reason.slice(0, 120));
	}

	return {
		server,
		webSocketServer,
		listen(port = Number(process.env.PORT || 8080), host = process.env.HOST || "0.0.0.0") {
			return new Promise((resolve, reject) => {
				server.once("error", reject);
				server.listen(port, host, () => {
					server.removeListener("error", reject);
					resolve(server.address());
				});
			});
		},
		close() {
			for (const peer of peersById.values()) peer.socket.close(1001, "Relay shutting down");
			for (const call of calls.values()) clearTimeout(call.timer);
			return new Promise((resolve, reject) => {
				webSocketServer.close((webSocketError) => {
					server.close((serverError) => {
						const error = webSocketError || serverError;
						if (error) reject(error);
						else resolve();
					});
				});
			});
		}
	};
}

function authorized(header, expectedToken) {
	if (typeof header !== "string" || !header.startsWith("Bearer ")) return false;
	const provided = Buffer.from(header.slice(7), "utf8");
	const expected = Buffer.from(expectedToken, "utf8");
	return provided.length === expected.length && crypto.timingSafeEqual(provided, expected);
}

function rejectUpgrade(socket, status, message) {
	socket.write(`HTTP/1.1 ${status} ${message}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
	socket.destroy();
}

function cleanIdentifier(value) {
	if (typeof value !== "string") return "";
	const identifier = value.trim().toLowerCase();
	if (!identifier || identifier.length > 64 || /[\u0000-\u001f\u007f]/.test(identifier)) return "";
	return identifier;
}

function cleanServerName(value) {
	if (typeof value !== "string") return "Online";
	const name = value.replace(/[\u0000-\u001f\u007f]/g, "").trim().slice(0, 48);
	return name || "Online";
}

if (require.main === module) {
	const relay = createRelayServer();
	relay.listen().then(({ port, address }) => {
		console.info(`Phonebyflux relay listening on ${address}:${port}`);
		console.info("Use TLS termination (wss://) at the hosting provider or reverse proxy.");
	}).catch((error) => {
		console.error("Could not start Phonebyflux relay:", error.message);
		process.exitCode = 1;
	});
}

module.exports = { createRelayServer };
