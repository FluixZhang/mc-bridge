// A loopback-only test player used by gameplay_audit.py. Newer 1.21 protocols
// keep players invulnerable until the client confirms it has finished loading.
const [port, version, username, ready] = process.argv.slice(2);
const bot = require('mineflayer').createBot({host: '127.0.0.1', port: Number(port), version, username, auth: 'offline'});
const timeout = setTimeout(() => process.exit(1), 45000);
bot.on('error', console.error);
bot.on('kicked', console.error);
bot.once('spawn', async () => {
  if (require('minecraft-data')(version).protocol.play.toServer.types.packet_player_loaded) {
    bot._client.write('player_loaded', {});
    await bot.waitForTicks(100);
  }
  require('node:fs').writeFileSync(ready, 'ready', {flag:'wx'});
  process.stdin.resume();
  process.stdin.once('end', () => { clearTimeout(timeout); bot.quit(); });
});
