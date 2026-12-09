"use strict";

const assert = require("node:assert/strict");
const { once } = require("node:events");
const { after, before, test } = require("node:test");
const { WebSocket } = require("ws");
const { createRelayServer } = require("./server");

const token = "local-test-token-".padEnd(40, "x");
const peers = [];
let relay;
let endpoint;

class TestPeer {
	constructor(socket) {
		this.socket = socket;
		this.messages = [];
		this.waiters = [];
		socket.on("message", (data) => {
			const message = JSON.parse(data.toString());
			const waiterIndex = this.waiters.findIndex((waiter) => waiter.type === message.type);
			if (waiterIndex >= 0) this.waiters.splice(waiterIndex, 1)[0].resolve(message);
			else this.messages.push(message);
		});
	}

	next(type) {
		const index = this.messages.findIndex((message) => message.type === type);
		if (index >= 0) return Promise.resolve(this.messages.splice(index, 1)[0]);
		return new Promise((resolve, reject) => {
			const timer = setTimeout(() => {
				this.waiters = this.waiters.filter((waiter) => waiter.resolve !== wrappedResolve);
				reject(new Error(`Timed out waiting for ${type}`));
			}, 2000);
			const wrappedResolve = (message) => {
				clearTimeout(timer);
				resolve(message);
			};
			this.waiters.push({ type, resolve: wrappedResolve });
		});
	}

	send(message) {
		this.socket.send(JSON.stringify(message));
	}

	close() {
		if (this.socket.readyState === WebSocket.OPEN) this.socket.close();
	}
}

async function connectPeer(id, name) {
	const socket = new WebSocket(endpoint, { headers: { authorization: `Bearer ${token}` } });
	const peer = new TestPeer(socket);
	peers.push(peer);
	await once(socket, "open");
	assert.equal((await peer.next("ready")).protocol, 1);
	peer.send({
		type: "hello",
		protocol: 1,
		playerId: id,
		username: name,
		server: "Test server"
	});
	return peer;
}

before(async () => {
	relay = createRelayServer({ token, logger: { warn() {} } });
	const address = await relay.listen(0, "127.0.0.1");
	endpoint = `ws://127.0.0.1:${address.port}`;
});

after(async () => {
	for (const peer of peers) peer.close();
	await relay.close();
});

test("requires a sufficiently long shared relay token", () => {
	assert.throws(() => createRelayServer({ token: "short" }), /at least 32 bytes/);
});

test("authenticates peers and routes friend status and messages", async () => {
	const alice = await connectPeer("11111111-1111-4111-8111-111111111111", "Alice");
	const bob = await connectPeer("22222222-2222-4222-8222-222222222222", "Bob");

	alice.send({ type: "friend_add", friend: "Bob" });
	assert.deepEqual(await alice.next("friend_status"), {
		type: "friend_status",
		friend: "Bob",
		online: true,
		server: "Test server"
	});
	assert.equal((await bob.next("friend_status")).friend, "Alice");

	alice.send({ type: "message", to: "Bob", text: "Hello from another server" });
	const delivered = await bob.next("message");
	assert.equal(delivered.type, "message");
	assert.equal(delivered.from, "Alice");
	assert.equal(delivered.text, "Hello from another server");
	assert.equal(typeof delivered.timestamp, "number");
});

test("routes accepted video calls, pose snapshots, and PCM frames", async () => {
	const alice = await connectPeer("33333333-3333-4333-8333-333333333333", "Caller");
	const bob = await connectPeer("44444444-4444-4444-8444-444444444444", "Friend");
	alice.send({ type: "friend_add", friend: "Friend" });
	await alice.next("friend_status");
	await bob.next("friend_status");

	const callId = "55555555-5555-4555-8555-555555555555";
	alice.send({ type: "call_start", callId, to: "Friend", mode: "video" });
	assert.equal((await bob.next("call_invite")).callId, callId);
	bob.send({ type: "call_response", callId, accept: true });
	assert.equal((await alice.next("call_accepted")).callId, callId);

	const pose = {
		type: "call_pose",
		callId,
		uuid: "33333333-3333-4333-8333-333333333333",
		name: "Caller",
		yaw: 20,
		pitch: -4,
		mainHand: { stack: { id: "minecraft:air" } },
		offHand: { stack: { id: "minecraft:air" } },
		armor: [{}, {}, {}, {}]
	};
	alice.send(pose);
	assert.deepEqual(await bob.next("call_pose"), pose);

	const audio = {
		type: "call_audio",
		callId,
		format: "pcm_s16le_48000_mono",
		data: Buffer.alloc(1920).toString("base64")
	};
	alice.send(audio);
	assert.deepEqual(await bob.next("call_audio"), audio);
});

test("rejects clients without the configured bearer token", async () => {
	const socket = new WebSocket(endpoint, { headers: { authorization: "Bearer wrong-token" } });
	const [request, response] = await once(socket, "unexpected-response");
	assert.ok(request);
	assert.equal(response.statusCode, 401);
	response.destroy();
});
