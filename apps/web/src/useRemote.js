import { useEffect, useRef, useState } from 'react';
import { createPreviewReceiver } from './previewReceiver';

const messages = {
  SHUTTER_PRESSED: 'Shutter pressed. Check Gallery on the tripod phone.',
  SHUTTER_TAPPED: 'Shutter pressed. Check Gallery on the tripod phone.',
  SHUTTER_NOT_FOUND: 'Select Photo mode on the tripod phone.',
  CAMERA_NOT_ACTIVE: 'Open Samsung Camera on the tripod phone.',
  PHONE_LOCKED: 'Unlock the tripod phone.',
  ACTION_UNCONFIRMED: 'Couldn’t confirm the shot. Check Gallery.',
  ACTION_REJECTED: 'Android rejected the shutter press.',
  TRY_AGAIN: 'Wait a moment before trying again.',
  STALE_REQUEST: 'The connection was slow. Try again.',
};

export function useRemote() {
  const socket = useRef(null);
  const inFlight = useRef(false);
  const [phase, setPhase] = useState('join');
  const [notice, setNotice] = useState('');
  const [previewStatus, setPreviewStatus] = useState('off');
  const [stream, setStream] = useState(null);
  const [countdown, setCountdown] = useState(null);

  function send(message) {
    const connection = socket.current;
    if (connection?.readyState !== WebSocket.OPEN) return false;
    connection.send(JSON.stringify(message));
    return true;
  }

  function join(invite) {
    socket.current?.close();
    inFlight.current = false;
    const connection = new WebSocket(
      `${location.protocol === 'https:' ? 'wss:' : 'ws:'}//${
        location.host
      }/socket`,
    );
    socket.current = connection;
    const preview = createPreviewReceiver({
      send: message => socket.current === connection && send(message),
      onStream: value => {
        if (socket.current === connection) setStream(value);
      },
      onStatus: value => {
        if (socket.current === connection) setPreviewStatus(value);
      },
    });
    setPhase('connecting');
    setNotice('');
    setPreviewStatus('off');
    setStream(null);
    setCountdown(null);
    connection.addEventListener('open', () => {
      if (socket.current === connection) send({ type: 'join', invite });
    });
    connection.addEventListener('message', event => {
      if (socket.current !== connection) return;
      const message = JSON.parse(event.data);
      if (message.type === 'rejected') {
        socket.current = null;
        connection.close();
        setPhase('join');
        setNotice(
          'That invite is invalid or expired. Check the code or scan a new QR.',
        );
      } else if (message.type === 'state') {
        setPhase(message.state);
      } else if (message.type === 'result') {
        inFlight.current = false;
        setCountdown(null);
        setPhase('ready');
        setNotice(messages[message.result] ?? 'The shutter did not respond.');
      } else if (message.type === 'countdown') {
        setCountdown(message.seconds > 0 ? message.seconds : null);
      } else if (message.type === 'ended') {
        preview.close();
        inFlight.current = false;
        setCountdown(null);
        setPhase('ended');
      } else if (['offer', 'ice', 'previewState'].includes(message.type)) {
        preview.receive(message);
      }
    });
    connection.addEventListener('close', () => {
      preview.close();
      if (socket.current !== connection) return;
      socket.current = null;
      if (inFlight.current) setNotice(messages.ACTION_UNCONFIRMED);
      inFlight.current = false;
      setCountdown(null);
      setPhase('ended');
    });
  }

  useEffect(() => {
    const invite = location.hash.slice(1);
    if (invite) {
      history.replaceState(null, '', location.pathname);
      join(invite);
    }
    return () => socket.current?.close();
  }, []);

  function takePhoto(delaySeconds) {
    if (phase !== 'ready' || inFlight.current) return;
    if (send({ type: 'takePhoto', delaySeconds })) {
      inFlight.current = true;
      setPhase('busy');
      setNotice('');
    }
  }

  function end() {
    send({ type: 'end' });
    const connection = socket.current;
    socket.current = null;
    connection?.close();
    inFlight.current = false;
    setCountdown(null);
    setStream(null);
    setPreviewStatus('off');
    setNotice('');
    setPhase('join');
  }

  return {
    phase,
    notice,
    join,
    takePhoto,
    previewStatus,
    stream,
    countdown,
    end,
  };
}
