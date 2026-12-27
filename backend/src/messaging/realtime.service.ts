import {
  Injectable,
  Logger,
  OnApplicationBootstrap,
  OnModuleDestroy,
} from '@nestjs/common';
import { HttpAdapterHost } from '@nestjs/core';
import { IncomingMessage, Server } from 'node:http';
import { Duplex } from 'node:stream';
import { WebSocket, WebSocketServer } from 'ws';
import { AuthService } from '../auth/auth.service';

export interface RealtimeEvent {
  type: string;
  [key: string]: unknown;
}

export const REALTIME_PATH = '/v1/ws';
const HEARTBEAT_INTERVAL_MS = 30_000;

interface TrackedSocket extends WebSocket {
  isAlive?: boolean;
  deviceId?: string;
}

/**
 * Delivers real-time events to connected clients over a WebSocket at
 * `/v1/ws`. Clients authenticate with `Authorization: Bearer <accessToken>`
 * and receive JSON events such as `message.new` and `message.read`.
 */
@Injectable()
export class RealtimeService implements OnApplicationBootstrap, OnModuleDestroy {
  private readonly logger = new Logger(RealtimeService.name);
  private readonly wss = new WebSocketServer({ noServer: true });
  private readonly connections = new Map<string, Set<TrackedSocket>>();
  private server?: Server;
  private heartbeat?: NodeJS.Timeout;
  private upgradeHandler?: (req: IncomingMessage, socket: Duplex, head: Buffer) => void;

  constructor(
    private readonly httpAdapterHost: HttpAdapterHost,
    private readonly auth: AuthService,
  ) {}

  onApplicationBootstrap(): void {
    const adapter = this.httpAdapterHost.httpAdapter;
    if (!adapter) return;
    const server = adapter.getHttpServer() as Server;
    this.server = server;
    this.upgradeHandler = (req, socket, head) => {
      void this.handleUpgrade(req, socket, head);
    };
    server.on('upgrade', this.upgradeHandler);
    this.heartbeat = setInterval(() => this.checkHeartbeats(), HEARTBEAT_INTERVAL_MS);
    this.heartbeat.unref?.();
  }

  onModuleDestroy(): void {
    if (this.heartbeat) clearInterval(this.heartbeat);
    this.heartbeat = undefined;
    if (this.server && this.upgradeHandler) {
      this.server.off('upgrade', this.upgradeHandler);
    }
    for (const sockets of this.connections.values()) {
      for (const socket of sockets) socket.terminate();
    }
    this.connections.clear();
    this.wss.close();
  }

  emitToUsers(userIds: string[], event: RealtimeEvent): void {
    const payload = JSON.stringify(event);
    for (const userId of new Set(userIds)) {
      const sockets = this.connections.get(userId);
      if (!sockets) continue;
      for (const socket of sockets) {
        if (socket.readyState === WebSocket.OPEN) socket.send(payload);
      }
    }
  }

  connectedUserIds(): string[] {
    return [...this.connections.keys()];
  }

  /** True when the user has at least one open WebSocket connection. */
  isUserConnected(userId: string): boolean {
    const sockets = this.connections.get(userId);
    return sockets !== undefined && sockets.size > 0;
  }

  /** Device ids that currently have an open WebSocket for this user. */
  connectedDeviceIds(userId: string): string[] {
    const sockets = this.connections.get(userId);
    if (!sockets) return [];
    const ids = new Set<string>();
    for (const socket of sockets) {
      if (socket.readyState === WebSocket.OPEN && socket.deviceId) {
        ids.add(socket.deviceId);
      }
    }
    return [...ids];
  }

  private async handleUpgrade(req: IncomingMessage, socket: Duplex, head: Buffer): Promise<void> {
    let pathname: string;
    try {
      pathname = new URL(req.url ?? '/', 'http://localhost').pathname;
    } catch {
      socket.destroy();
      return;
    }
    if (pathname !== REALTIME_PATH) {
      socket.destroy();
      return;
    }

    const header = req.headers.authorization;
    const token = header?.startsWith('Bearer ') ? header.slice('Bearer '.length).trim() : '';
    let userId: string;
    let deviceId: string;
    try {
      if (!token) throw new Error('Missing token');
      const payload = await this.auth.verifyAccessToken(token);
      userId = payload.sub;
      deviceId = payload.did;
    } catch {
      rejectUpgrade(socket, 401, 'Unauthorized');
      return;
    }

    this.wss.handleUpgrade(req, socket, head, (ws) => {
      this.register(userId, deviceId, ws as TrackedSocket);
    });
  }

  private register(userId: string, deviceId: string, ws: TrackedSocket): void {
    ws.isAlive = true;
    ws.deviceId = deviceId;
    let set = this.connections.get(userId);
    if (!set) {
      set = new Set();
      this.connections.set(userId, set);
    }
    set.add(ws);
    this.logger.debug(`Realtime client connected for user ${userId}`);

    ws.on('pong', () => {
      ws.isAlive = true;
    });
    ws.on('close', () => this.unregister(userId, ws));
    ws.on('error', () => this.unregister(userId, ws));
    ws.on('message', (data) => {
      // Clients send a small ping to check the link; the server answers.
      try {
        const frame = JSON.parse(data.toString()) as { type?: string };
        if (frame.type === 'ping') {
          ws.send(JSON.stringify({ type: 'pong' }));
        }
      } catch {
        // Ignore frames that are not JSON.
      }
    });
    ws.send(JSON.stringify({ type: 'connected', userId }));
  }

  private unregister(userId: string, ws: TrackedSocket): void {
    const set = this.connections.get(userId);
    if (!set) return;
    set.delete(ws);
    if (set.size === 0) this.connections.delete(userId);
  }

  private checkHeartbeats(): void {
    for (const [userId, set] of this.connections) {
      for (const socket of set) {
        if (socket.isAlive === false) {
          socket.terminate();
          this.unregister(userId, socket);
          continue;
        }
        socket.isAlive = false;
        try {
          socket.ping();
        } catch {
          socket.terminate();
          this.unregister(userId, socket);
        }
      }
    }
  }
}

function rejectUpgrade(socket: Duplex, status: number, message: string): void {
  const text = status === 401 ? 'Unauthorized' : message;
  socket.write(
    `HTTP/1.1 ${status} ${text}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`,
  );
  socket.destroy();
}
