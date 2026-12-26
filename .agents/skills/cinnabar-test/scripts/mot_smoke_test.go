// Go's overlay compiles this test with core/proxy from https://github.com/cinnabar-mc/cinnabar.
// Cinnabar is licensed under the PolyForm Noncommercial License 1.0.0.
// https://polyformproject.org/licenses/noncommercial/1.0.0

package proxy

import (
	"bytes"
	"context"
	"encoding/binary"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/hashimthearab/rust-mcbe/core/internal/bridgecontract"
	"github.com/hashimthearab/rust-mcbe/core/internal/streamnet"
	"github.com/sandertv/gophertunnel/minecraft/protocol"
	"github.com/sandertv/gophertunnel/minecraft/protocol/packet"
)

const motMessage = "mot-cinnabar-smoke"

type motProbe struct {
	t                        *testing.T
	conn                     *streamnet.FramedConn
	runtimeID                uint64
	center                   protocol.ChunkPos
	landing                  map[protocol.SubChunkOffset][]byte
	shells                   map[protocol.SubChunkPos]bool
	pending                  map[protocol.SubChunkOffset]int
	requested, spawned, echo bool
}

func TestMOTSmoke(t *testing.T) {
	dir := t.TempDir()
	newTestSessionServer(t, dir, func(server *sessionServer) {
		server.prepared.resolveTarget = func(context.Context) (*resolvedUpstreamTarget, error) {
			return rakNetTarget("127.0.0.1:" + os.Getenv("MOT_PORT"))
		}
	})
	request := testSessionConnect(t)
	request.ClientCache = false
	t.Logf("Cinnabar core RakNet protocol=%d", request.Protocol)
	client, frames := dialTestSession(t, dir, request)
	if err := client.SetDeadline(time.Now().Add(25 * time.Second)); err != nil {
		t.Fatal(err)
	}
	probe := motProbe{
		t: t, conn: client,
		landing: make(map[protocol.SubChunkOffset][]byte),
		shells:  make(map[protocol.SubChunkPos]bool),
		pending: make(map[protocol.SubChunkOffset]int),
	}
	pool := packet.NewServerPool()
	for frame := range frames {
		for _, data := range motPackets(t, frame) {
			id, ok := sessionPacketID(data)
			if !ok {
				t.Fatal("invalid packet header")
			}
			switch id {
			case packet.IDStartGame, packet.IDLevelChunk, packet.IDSubChunk, packet.IDPlayStatus, packet.IDText:
				probe.receive(id, decodeSessionPacket(pool, data, 0, true))
			}
		}
		if probe.requested && len(probe.pending) == 0 && probe.spawned && probe.echo {
			return
		}
	}
	t.Fatalf("closed or timed out: runtimeID=%d pending=%v spawn=%t echo=%t", probe.runtimeID, probe.pending, probe.spawned, probe.echo)
}

func motPackets(t *testing.T, frame []byte) [][]byte {
	t.Helper()
	if len(frame) == 0 {
		t.Fatal("empty Cinnabar frame")
	}
	body := frame[1:]
	switch frame[0] {
	case bridgecontract.SessionKindHandoff:
		if len(body) < 4 || int(binary.BigEndian.Uint32(body)) > len(body)-4 {
			t.Fatal("invalid handoff")
		}
		body = body[4+binary.BigEndian.Uint32(body):]
	case bridgecontract.SessionKindBatch:
	case bridgecontract.SessionKindDisconnect:
		t.Fatalf("disconnect: %s", body)
	default:
		t.Fatalf("unexpected frame kind %d", frame[0])
	}
	packets, err := splitSessionBatch(body)
	if err != nil {
		t.Fatal(err)
	}
	return packets
}

func (p *motProbe) send(pk packet.Packet) {
	frame := appendSessionBatchPacket([]byte{bridgecontract.SessionKindBatch}, encodeTestPacket(pk))
	if _, err := p.conn.Write(frame); err != nil {
		p.t.Fatal(err)
	}
}

func (p *motProbe) receive(id uint32, pk packet.Packet) {
	switch v := pk.(type) {
	case *packet.StartGame:
		if v.EntityRuntimeID == 0 {
			p.t.Fatal("StartGame missing runtime ID")
		}
		p.runtimeID = v.EntityRuntimeID
		p.center = protocol.ChunkPos{int32(v.PlayerPosition[0]) >> 4, int32(v.PlayerPosition[2]) >> 4}
		p.t.Logf("StartGame runtimeID=%d position=%v", p.runtimeID, v.PlayerPosition)
		p.send(&packet.RequestChunkRadius{ChunkRadius: 8, MaxChunkRadius: 8})
	case *packet.LevelChunk:
		p.requestTerrain(v)
	case *packet.SubChunk:
		p.checkTerrain(v)
	case *packet.PlayStatus:
		if v.Status != packet.PlayStatusPlayerSpawn {
			return
		}
		if p.runtimeID == 0 {
			p.t.Fatal("spawn before StartGame")
		}
		p.spawned = true
		p.t.Log("PLAYER_SPAWN")
		p.send(&packet.SetLocalPlayerAsInitialised{EntityRuntimeID: p.runtimeID})
		p.send(&packet.Text{TextType: packet.TextTypeChat, SourceName: "Steve", Message: motMessage})
	case *packet.Text:
		if p.spawned && strings.Contains(v.Message, motMessage) {
			p.echo = true
			p.t.Logf("chat echo %q", v.Message)
		}
	default:
		p.t.Fatalf("Cinnabar failed to decode server packet %d", id)
	}
}

func (p *motProbe) requestTerrain(chunk *packet.LevelChunk) {
	limit, pull := chunk.SubChunkLimit.Value()
	p.shells[protocol.SubChunkPos{chunk.Position.X(), 0, chunk.Position.Z()}] = pull && limit != 0
	if p.requested {
		return
	}
	dx, dz := chunk.Position.X()-p.center.X(), chunk.Position.Z()-p.center.Z()
	if dx < -2 || dx > 2 || dz < -2 || dz > 2 {
		return
	}
	offset := protocol.SubChunkOffset{int8(dx), 0, int8(dz)}
	outer := dx == -2 || dx == 2 || dz == -2 || dz == 2
	if chunk.Dimension != 0 || chunk.CacheEnabled || pull != outer {
		p.t.Fatalf("unexpected column at %v: dimension=%d cache=%t pull=%t", offset, chunk.Dimension, chunk.CacheEnabled, pull)
	}
	if pull {
		if limit == 0 {
			p.t.Fatalf("empty pull column at %v", offset)
		}
		p.pending[offset] = 0
	} else {
		if chunk.SubChunkCount == 0 || len(chunk.RawPayload) == 0 {
			p.t.Fatalf("empty landing column at %v", offset)
		}
		p.landing[offset] = chunk.RawPayload
	}
	if len(p.landing) != 9 || len(p.pending) != 16 {
		return
	}
	p.requested = true
	p.t.Logf("LevelChunk 3x3 full + 16 pull center=%v", p.center)
	var offsets []protocol.SubChunkOffset
	for offset := range p.pending {
		offsets = append(offsets, offset)
	}
	p.send(&packet.SubChunkRequest{Position: protocol.SubChunkPos{p.center.X(), 0, p.center.Z()}, Offsets: offsets})
}

func (p *motProbe) checkTerrain(chunk *packet.SubChunk) {
	if chunk.Dimension != 0 || chunk.CacheEnabled || len(chunk.SubChunkEntries) == 0 {
		p.t.Fatalf("unexpected SubChunk %v", chunk.Position)
	}
	if p.shells[chunk.Position] {
		// A delayed fill is relative to its own column. It cannot satisfy a pending client request.
		for _, entry := range chunk.SubChunkEntries {
			y := entry.Offset[1]
			if entry.Offset != (protocol.SubChunkOffset{0, y, 0}) || y < -4 || y > 0 {
				p.t.Fatalf("unexpected fill offset %v at %v", entry.Offset, chunk.Position)
			}
			if y == 0 {
				p.checkGround(entry)
			} else if entry.Result != protocol.SubChunkResultSuccessAllAir {
				p.t.Fatalf("non-air fill below flat ground at %v, y=%d", chunk.Position, y)
			}
		}
		return
	}
	if !p.requested || chunk.Position != (protocol.SubChunkPos{p.center.X(), 0, p.center.Z()}) {
		p.t.Fatalf("unannounced SubChunk %v", chunk.Position)
	}
	var retry []protocol.SubChunkOffset
	for _, entry := range chunk.SubChunkEntries {
		tries, expected := p.pending[entry.Offset]
		if !expected {
			p.t.Fatalf("unexpected offset %v", entry.Offset)
		}
		if entry.Result == protocol.SubChunkResultChunkNotFound && tries < 8 {
			p.pending[entry.Offset]++
			p.t.Logf("ChunkNotFound %v retry %d", entry.Offset, tries+1)
			retry = append(retry, entry.Offset)
			continue
		}
		p.checkGround(entry)
		delete(p.pending, entry.Offset)
		p.t.Logf("SubChunk offset=%v", entry.Offset)
	}
	if len(retry) > 0 {
		// Let generation advance before requesting the missing sections again.
		time.Sleep(750 * time.Millisecond)
		p.send(&packet.SubChunkRequest{Position: chunk.Position, Offsets: retry})
	}
}

func (p *motProbe) checkGround(entry protocol.SubChunkEntry) {
	data, ok := entry.RawPayload.Value()
	if entry.Result != protocol.SubChunkResultSuccess || !ok || len(data) == 0 {
		p.t.Fatalf("empty flat terrain %v, result=%d", entry.Offset, entry.Result)
	}
	// The disposable flat world has identical ground in section zero of every column.
	for landing, column := range p.landing {
		if !bytes.Contains(column, data) {
			p.t.Fatalf("landing column %v missing the ground received at %v", landing, entry.Offset)
		}
	}
}
