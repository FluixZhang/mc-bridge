// Test-only offline player; install mineflayer@4.37.0 outside the build and set NODE_PATH.
const { createBot } = require('mineflayer');
const { setTimeout: delay } = require('node:timers/promises');
const bot = createBot({ host: '127.0.0.1', port: Number(process.argv[2]), version: process.argv[3], username: process.argv[4] || 'AuditPlayer', auth: 'offline' });
const timeout = setTimeout(() => process.exit(1), 45000);
bot.on('error', console.error);
bot.on('kicked', console.error);
const displayed = new Set();
bot.on('messagestr', text => {
  for (const expected of ['hello AuditPlayer', 'audit-panel AuditPlayer']) {
    if (text.endsWith(expected)) displayed.add(expected);
  }
});
bot.once('spawn', async () => {
  if (process.argv[4]) {
    // Hold this real player online until the parent has completed IPC commands.
    // 1.21.11 defers damage until this play-state acknowledgement.
    if (bot.registry.protocol.play.toServer.types.packet_player_loaded) {
      bot._client.write('player_loaded', {});
      // Spawn protection also uses server ticks; do not /kill in the join tick.
      await bot.waitForTicks(100);
    }
    require('node:fs').writeFileSync(process.argv[5], 'ready', {flag: 'wx'});
    process.stdin.resume();
    process.stdin.once('end', () => { clearTimeout(timeout); bot.quit(); });
    return;
  }
  // Multiple plain messages bracket the private message; do not claim a negative test
  // unless the server also confirms the whisper back to the sender.
  let privateSeen = false;
  bot.on('messagestr', text => { if (text.includes('audit-secret')) privateSeen = true; });
  for (const msg of ['audit-public', '/msg AuditPlayer audit-secret', '/me audit-action', '/say audit-player-say', 'audit-end']) {
    bot.chat(msg);
    await delay(650);
  }
  await delay(600);
  clearTimeout(timeout);
  bot.quit();
  process.exitCode = privateSeen && displayed.size === 2 ? 0 : 1;
});
