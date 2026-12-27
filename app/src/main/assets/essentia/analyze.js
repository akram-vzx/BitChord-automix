// Tempo, beat grid and key of one song, with essentia.js. Runs inside a hidden WebView.
//
// The song arrives as consecutive stretches of mono PCM at 44.1 kHz (see EssentiaAnalyzer.kt): each stretch
// is analysed on its own, so progress is real and memory stays small, and the beats found in all of them are
// then fitted by one line, beat time = first + n * period, over the whole song. That fit is what gives the
// tempo its precision: it rests on hundreds of beats, not on one estimate.
var EssentiaJob = (function () {
  var RATE = 44100;
  var EDGE_SEC = 2.5; // beats this close to a seam between stretches are the least reliable ones

  function median(values) {
    var sorted = values.slice().sort(function (a, b) { return a - b; });
    var n = sorted.length;
    if (n === 0) return 0;
    return n % 2 ? sorted[(n - 1) / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
  }

  // A tempo and its double or half are the same beat grid: fold every estimate next to the first reliable one.
  function fold(bpm, ref) {
    while (bpm < ref / 1.41) bpm *= 2;
    while (bpm >= ref * 1.41) bpm /= 2;
    return bpm;
  }

  function fitGrid(ticks, period0) {
    var first = ticks[0];
    var period = period0;
    var points = [];
    for (var pass = 0; pass < 10; pass++) {
      var threshold = [0.25, 0.25, 0.25, 0.12, 0.12, 0.08, 0.08, 0.06, 0.06, 0.06][pass] * period;
      points = [];
      for (var i = 0; i < ticks.length; i++) {
        var n = Math.round((ticks[i] - first) / period);
        if (Math.abs(ticks[i] - (first + n * period)) < threshold) points.push([n, ticks[i]]);
      }
      if (points.length < 8) break;
      var sn = 0, st = 0, snn = 0, snt = 0, m = points.length;
      for (var j = 0; j < m; j++) {
        sn += points[j][0]; st += points[j][1]; snn += points[j][0] * points[j][0]; snt += points[j][0] * points[j][1];
      }
      var denominator = m * snn - sn * sn;
      if (Math.abs(denominator) < 1e-9) break;
      var slope = (m * snt - sn * st) / denominator;
      var intercept = (st - slope * sn) / m;
      if (!(slope > 0.2 && slope < 2.0)) break;
      first = intercept;
      period = slope;
    }
    // How much of what was heard sits on the grid: judged on the grid itself or on half its period, because
    // the tracker sometimes finds every beat and sometimes every other one.
    function closeOn(step) {
      var close = 0;
      for (var k = 0; k < ticks.length; k++) {
        var nn = Math.round((ticks[k] - first) / step);
        if (Math.abs(ticks[k] - (first + nn * step)) < 0.1 * step) close++;
      }
      return ticks.length ? close / ticks.length : 0;
    }
    return { first: first, period: period, fit: Math.max(closeOn(period), closeOn(period / 2)) };
  }

  // Which of the four beats of a bar is the first: the one the kick drum lands on most. The low end of a few
  // seconds around each beat, summed per beat position, and the strongest position wins.
  function barPhase(samples, startSec, grid) {
    var energy = [0, 0, 0, 0];
    var alpha = 1 - Math.exp(-2 * Math.PI * 150 / RATE);
    var low = new Float32Array(samples.length);
    var y = 0;
    for (var i = 0; i < samples.length; i++) { y += alpha * (samples[i] - y); low[i] = y; }
    var window = Math.floor(0.09 * RATE);
    var endSec = startSec + samples.length / RATE;
    var n0 = Math.ceil((startSec - grid.first) / grid.period);
    for (var n = n0; ; n++) {
      var t = grid.first + n * grid.period;
      if (t + 0.1 > endSec) break;
      var at = Math.floor((t - startSec) * RATE);
      if (at < 0) continue;
      var sum = 0;
      for (var s = at; s < at + window && s < low.length; s++) sum += low[s] * low[s];
      energy[((n % 4) + 4) % 4] += sum;
    }
    return energy;
  }

  function release(thing) {
    try { if (thing && thing.delete) thing.delete(); } catch (e) {}
  }

  // Beats found elsewhere ("beat this!"): the same single line is fitted through them, at the tempo they were
  // found at, and the bar starts on the beat position their downbeats agree on most.
  function gridFromTicks(ticks) {
    var gaps = [];
    for (var i = 1; i < ticks.length; i++) gaps.push(ticks[i] - ticks[i - 1]);
    var typical = median(gaps);
    var sum = 0, n = 0;
    for (var j = 0; j < gaps.length; j++) {
      if (Math.abs(gaps[j] - typical) <= 0.1 * typical) { sum += gaps[j]; n++; }
    }
    return fitGrid(ticks, n ? sum / n : typical);
  }

  function phaseFromDownbeats(downbeats, grid) {
    var votes = [0, 0, 0, 0];
    var total = 0;
    for (var i = 0; i < downbeats.length; i++) {
      var n = Math.round((downbeats[i] - grid.first) / grid.period);
      if (Math.abs(downbeats[i] - (grid.first + n * grid.period)) > 0.25 * grid.period) continue;
      votes[((n % 4) + 4) % 4]++;
      total++;
    }
    if (!total) return -1;
    var best = 0;
    for (var p = 1; p < 4; p++) if (votes[p] > votes[best]) best = p;
    return best;
  }

  // job: { chunks, chunkSec, hopSec, duration, ticks?, downbeats? }. fetchChunk(i) resolves with the ArrayBuffer of stretch i.
  async function run(ess, job, fetchChunk, progress) {
    var given = !!job.ticks;
    var ticks = given ? job.ticks.slice() : [];
    var bpms = [];
    var keyVotes = {};
    var loudest = { rms: -1, index: -1 };
    for (var c = 0; c < job.chunks; c++) {
      var buffer = await fetchChunk(c);
      var samples = new Float32Array(buffer);
      if (samples.length >= RATE * 8) {
        var signal = ess.arrayToVector(samples);
        if (!given) {
          var rhythm = ess.RhythmExtractor2013(signal, 208, 'multifeature', 40);
          var start = c * job.hopSec;
          var end = start + samples.length / RATE;
          var found = rhythm.ticks.size() ? Array.prototype.slice.call(ess.vectorToArray(rhythm.ticks)) : [];
          for (var i = 0; i < found.length; i++) {
            var t = found[i];
            if (c > 0 && t < EDGE_SEC) continue;
            if (c < job.chunks - 1 && t > end - start - EDGE_SEC) continue;
            ticks.push(start + t);
          }
          if (rhythm.bpm > 0) bpms.push(rhythm.bpm);
          release(rhythm.ticks); release(rhythm.estimates); release(rhythm.bpmIntervals);
        }
        var key = ess.KeyExtractor(signal);
        var name = key.key + ' ' + key.scale;
        keyVotes[name] = (keyVotes[name] || 0) + Math.max(0.01, key.strength);
        var sumSquares = 0;
        for (var q = 0; q < samples.length; q += 8) sumSquares += samples[q] * samples[q];
        var rms = sumSquares / (samples.length / 8);
        if (rms > loudest.rms) loudest = { rms: rms, index: c };
        release(signal);
      }
      progress((c + 1) / (job.chunks + 1));
    }
    if ((!given && bpms.length === 0) || ticks.length < 16) return { ok: false, reason: 'no beats found' };

    ticks.sort(function (a, b) { return a - b; });
    var grid;
    var phase = -1;
    if (given) {
      grid = gridFromTicks(ticks);
      phase = phaseFromDownbeats(job.downbeats || [], grid);
    } else {
      var ref = median(bpms);
      var folded = [];
      for (var b = 0; b < bpms.length; b++) folded.push(fold(bpms[b], ref));
      var bpm0 = median(folded);
      grid = fitGrid(ticks, 60 / bpm0);
      // The grid is kept in the range the app lists tempos in: a song found at 72 is a 144 song, and the fit is
      // done again on that period so the beats between are on it too.
      var folded0 = 60 / grid.period;
      var wanted = folded0;
      while (wanted < 80) wanted *= 2;
      while (wanted >= 160) wanted /= 2;
      if (Math.abs(wanted - folded0) > 1e-6) grid = fitGrid(ticks, 60 / wanted);
    }

    if (phase < 0) {
      phase = 0;
      if (loudest.index >= 0 && grid.fit > 0.4) {
        var heard = new Float32Array(await fetchChunk(loudest.index));
        var energy = barPhase(heard, loudest.index * job.hopSec, grid);
        var bestEnergy = -1;
        for (var p = 0; p < 4; p++) if (energy[p] > bestEnergy) { bestEnergy = energy[p]; phase = p; }
      }
    }
    progress(1);

    var bestKey = '', bestVote = -1, totalVote = 0;
    for (var name2 in keyVotes) { totalVote += keyVotes[name2]; if (keyVotes[name2] > bestVote) { bestVote = keyVotes[name2]; bestKey = name2; } }
    // The first beat on the grid that is at or after the start of the song.
    var firstBeat = grid.first - Math.floor(grid.first / grid.period + 1e-9) * grid.period;
    var firstIndex = Math.round((firstBeat - grid.first) / grid.period);
    return {
      ok: true,
      bpm: 60 / grid.period,
      period: grid.period,
      firstBeat: firstBeat,
      // How many beats after the first one the bar's first beat comes (0..3).
      barOffset: (((phase - firstIndex) % 4) + 4) % 4,
      fit: grid.fit,
      beats: ticks.length,
      key: bestKey,
      keyConfidence: totalVote > 0 ? bestVote / totalVote : 0,
      ticks: job.debug ? ticks : undefined
    };
  }

  async function boot(locate) {
    var module = await EssentiaWASM({ locateFile: locate });
    return new Essentia(module);
  }

  return { boot: boot, run: run, fitGrid: fitGrid };
})();
if (typeof module !== 'undefined') module.exports = EssentiaJob;
