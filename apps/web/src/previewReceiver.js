export function createPreviewReceiver({send, onStream, onStatus}) {
  let peer = null;
  let timer;
  let generation = 0;
  let candidates = [];

  function close() {
    generation += 1;
    clearTimeout(timer);
    candidates = [];
    const previous = peer;
    peer = null;
    previous?.close();
    onStream(null);
  }

  function unavailable() {
    close();
    onStatus('unavailable');
    send({type: 'previewState', status: 'unavailable'});
  }

  async function addCandidate(connection, candidate) {
    try {
      await connection.addIceCandidate(candidate);
    } catch (error) {
      // Other interfaces can still provide a usable connection.
      console.debug('An ICE candidate was skipped.', error.name);
    }
  }

  async function acceptOffer(sdp) {
    if (peer) return;
    if (!globalThis.RTCPeerConnection) {
      unavailable();
      return;
    }
    const request = generation;
    const connection = new RTCPeerConnection({iceServers: []});
    peer = connection;
    connection.onicecandidate = ({candidate}) => {
      if (generation !== request || !candidate) return;
      send({type: 'ice', candidate: candidate.candidate, mid: candidate.sdpMid ?? '',
        index: candidate.sdpMLineIndex ?? 0});
    };
    connection.ontrack = ({track}) => {
      if (generation === request) onStream(new MediaStream([track]));
    };
    connection.onconnectionstatechange = () => {
      if (generation !== request) return;
      if (connection.connectionState === 'connected') clearTimeout(timer);
      if (connection.connectionState === 'failed') unavailable();
    };

    try {
      await connection.setRemoteDescription({type: 'offer', sdp});
      if (generation !== request) return;
      for (const candidate of candidates.splice(0)) await addCandidate(connection, candidate);
      const answer = await connection.createAnswer();
      await connection.setLocalDescription(answer);
      if (generation === request) send({type: 'answer', sdp: answer.sdp});
    } catch {
      if (generation === request) unavailable();
    }
  }

  function receive(message) {
    if (message.type === 'previewState') {
      close();
      onStatus(message.status);
      if (message.status === 'starting') timer = setTimeout(unavailable, 18_000);
    } else if (message.type === 'offer') {
      acceptOffer(message.sdp).catch(unavailable);
    } else if (message.type === 'ice') {
      const candidate = {candidate: message.candidate, sdpMid: message.mid || null,
        sdpMLineIndex: message.index};
      if (peer?.remoteDescription) {
        void addCandidate(peer, candidate);
      } else if (candidates.length < 64) {
        candidates.push(candidate);
      }
    }
  }

  return {receive, close};
}
