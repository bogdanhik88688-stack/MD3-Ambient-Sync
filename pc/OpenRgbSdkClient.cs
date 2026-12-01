using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Net.Sockets;
using System.Text;

namespace AmbientSyncPC
{
    public class OpenRgbControllerSummary
    {
        public int Index;
        public string Name = "";
        public int LedCount;
        public Color CurrentColor = Color.FromArgb(103, 80, 164);
    }

    /// <summary>
    /// Zero-dependency OpenRGB SDK Binary TCP Client (default port 6742).
    /// Compatible with Nollie8/16/32 USB ARGB controllers and all OpenRGB hardware.
    /// </summary>
    public sealed class OpenRgbSdkClient : IDisposable
    {
        private const uint PKT_REQUEST_CONTROLLER_COUNT = 0;
        private const uint PKT_REQUEST_CONTROLLER_DATA = 1;
        private const uint PKT_REQUEST_PROTOCOL_VERSION = 40;
        private const uint PKT_SET_CLIENT_NAME = 50;
        private const uint PKT_RGBCONTROLLER_UPDATELEDS = 1050;
        private const uint PKT_RGBCONTROLLER_SETCUSTOMMODE = 1100;

        private readonly object _lock = new object();
        private TcpClient _client;
        private NetworkStream _stream;
        private string _host = "127.0.0.1";
        private int _port = 6742;
        private uint _protocolVersion = 3;
        private DateTime _lastConnectAttemptUtc = DateTime.MinValue;
        private readonly List<OpenRgbControllerSummary> _controllers = new List<OpenRgbControllerSummary>();

        public string StatusText { get; private set; }
        public bool IsConnected { get; private set; }
        public int ControllerCount { get { lock (_lock) { return _controllers.Count; } } }

        public OpenRgbSdkClient()
        {
            StatusText = "OpenRGB (6742): ожидание Nollie / OpenRGB SDK";
        }

        public List<OpenRgbControllerSummary> GetControllersSnapshot()
        {
            lock (_lock)
            {
                return new List<OpenRgbControllerSummary>(_controllers);
            }
        }

        public bool EnsureConnectedAndRefresh(string host, int port, bool forceNow)
        {
            lock (_lock)
            {
                if (!string.IsNullOrEmpty(host)) _host = host.Trim();
                if (port > 0) _port = port;

                if (_client != null && _client.Connected && _stream != null && !forceNow)
                {
                    return true;
                }

                if (!forceNow && (DateTime.UtcNow - _lastConnectAttemptUtc).TotalSeconds < 4.5)
                {
                    return IsConnected;
                }
                _lastConnectAttemptUtc = DateTime.UtcNow;

                DisconnectLocked();

                try
                {
                    var tcp = new TcpClient();
                    IAsyncResult ar = tcp.BeginConnect(_host, _port, null, null);
                    if (!ar.AsyncWaitHandle.WaitOne(TimeSpan.FromMilliseconds(350)))
                    {
                        try { tcp.Close(); } catch { }
                        IsConnected = false;
                        StatusText = "OpenRGB (" + _host + ":" + _port + ") не запущен — готов к Nollie";
                        return false;
                    }
                    tcp.EndConnect(ar);
                    tcp.ReceiveTimeout = 600;
                    tcp.SendTimeout = 600;
                    tcp.NoDelay = true;

                    _client = tcp;
                    _stream = tcp.GetStream();

                    // Negotiate protocol version (try v3, fallback nicely)
                    try
                    {
                        byte[] verPayload = BitConverter.GetBytes((uint)3);
                        SendPacketLocked(0, PKT_REQUEST_PROTOCOL_VERSION, verPayload);
                        uint rDev, rId;
                        byte[] rData;
                        if (TryReadPacketLocked(out rDev, out rId, out rData) && rData != null && rData.Length >= 4)
                        {
                            uint serverVer = BitConverter.ToUInt32(rData, 0);
                            _protocolVersion = Math.Min(3u, serverVer);
                        }
                    }
                    catch
                    {
                        _protocolVersion = 0;
                    }

                    byte[] nameBytes = Encoding.UTF8.GetBytes("MD3 Ambient Sync v2.1.8.5\0");
                    SendPacketLocked(0, PKT_SET_CLIENT_NAME, nameBytes);

                    RefreshControllersLocked();
                    IsConnected = true;
                    StatusText = _controllers.Count > 0
                        ? ("OpenRGB подключён (" + _controllers.Count + " контрол.)")
                        : "OpenRGB подключён (0 устройств)";
                    return true;
                }
                catch (Exception ex)
                {
                    DisconnectLocked();
                    IsConnected = false;
                    StatusText = "OpenRGB (" + _host + ":" + _port + "): " + ex.Message;
                    return false;
                }
            }
        }

        public bool PushColorToAll(Color color, string host, int port)
        {
            lock (_lock)
            {
                if (!EnsureConnectedAndRefresh(host, port, false)) return false;
                if (_controllers.Count == 0) RefreshControllersLocked();
                if (_controllers.Count == 0) return false;

                try
                {
                    int pushed = 0;
                    foreach (var ctrl in _controllers)
                    {
                        if (ctrl.LedCount <= 0) continue;
                        int count = Math.Min(ctrl.LedCount, 1024);
                        int dataSize = 4 + 2 + (count * 4);
                        byte[] payload = new byte[dataSize];
                        Array.Copy(BitConverter.GetBytes((uint)dataSize), 0, payload, 0, 4);
                        Array.Copy(BitConverter.GetBytes((ushort)count), 0, payload, 4, 2);
                        int off = 6;
                        for (int i = 0; i < count; i++)
                        {
                            payload[off++] = color.R;
                            payload[off++] = color.G;
                            payload[off++] = color.B;
                            payload[off++] = 0;
                        }
                        SendPacketLocked((uint)ctrl.Index, PKT_RGBCONTROLLER_UPDATELEDS, payload);
                        ctrl.CurrentColor = color;
                        pushed++;
                    }
                    return pushed > 0;
                }
                catch
                {
                    DisconnectLocked();
                    IsConnected = false;
                    StatusText = "OpenRGB: соединение прервано";
                    return false;
                }
            }
        }

        public bool SetCustomModeOnAll()
        {
            lock (_lock)
            {
                if (!IsConnected || _stream == null) return false;
                try
                {
                    foreach (var ctrl in _controllers)
                    {
                        SendPacketLocked((uint)ctrl.Index, PKT_RGBCONTROLLER_SETCUSTOMMODE, new byte[0]);
                    }
                    return true;
                }
                catch { return false; }
            }
        }

        public bool TryReadDominantColor(string host, int port, out Color outColor)
        {
            outColor = Color.Empty;
            lock (_lock)
            {
                if (!EnsureConnectedAndRefresh(host, port, false)) return false;
                try
                {
                    RefreshControllersLocked();
                    long sumR = 0, sumG = 0, sumB = 0;
                    int cnt = 0;
                    foreach (var c in _controllers)
                    {
                        if (c.LedCount > 0 && (c.CurrentColor.R + c.CurrentColor.G + c.CurrentColor.B) > 6)
                        {
                            sumR += c.CurrentColor.R;
                            sumG += c.CurrentColor.G;
                            sumB += c.CurrentColor.B;
                            cnt++;
                        }
                    }
                    if (cnt == 0 && _controllers.Count > 0)
                    {
                        outColor = _controllers[0].CurrentColor;
                        return true;
                    }
                    if (cnt > 0)
                    {
                        outColor = Color.FromArgb((int)(sumR / cnt), (int)(sumG / cnt), (int)(sumB / cnt));
                        return true;
                    }
                }
                catch
                {
                    DisconnectLocked();
                }
                return false;
            }
        }

        private void RefreshControllersLocked()
        {
            _controllers.Clear();
            SendPacketLocked(0, PKT_REQUEST_CONTROLLER_COUNT, new byte[0]);
            uint devIdx, pktId;
            byte[] data;
            if (!TryReadPacketLocked(out devIdx, out pktId, out data) || data == null || data.Length < 4)
            {
                return;
            }
            int count = (int)Math.Min(64u, BitConverter.ToUInt32(data, 0));
            for (int i = 0; i < count; i++)
            {
                byte[] reqPayload = _protocolVersion >= 1 ? BitConverter.GetBytes(_protocolVersion) : new byte[0];
                SendPacketLocked((uint)i, PKT_REQUEST_CONTROLLER_DATA, reqPayload);
                uint d2, p2;
                byte[] cData;
                if (TryReadPacketLocked(out d2, out p2, out cData) && cData != null && cData.Length > 12)
                {
                    _controllers.Add(ParseControllerSummary(i, cData));
                }
            }
        }

        private OpenRgbControllerSummary ParseControllerSummary(int idx, byte[] buf)
        {
            var summary = new OpenRgbControllerSummary { Index = idx, Name = "Controller #" + idx, LedCount = 1 };
            try
            {
                using (var ms = new MemoryStream(buf))
                using (var br = new BinaryReader(ms))
                {
                    br.ReadUInt32(); // data_size
                    br.ReadInt32();  // type
                    summary.Name = ReadOrgbString(br);
                    if (_protocolVersion >= 1) ReadOrgbString(br); // vendor
                    ReadOrgbString(br); // description
                    ReadOrgbString(br); // version
                    ReadOrgbString(br); // serial
                    ReadOrgbString(br); // location

                    ushort numModes = br.ReadUInt16();
                    br.ReadInt32(); // active_mode
                    for (int m = 0; m < numModes; m++)
                    {
                        ReadOrgbString(br); // mode name
                        br.ReadInt32(); // value
                        br.ReadUInt32(); // flags
                        br.ReadUInt32(); // speed_min
                        br.ReadUInt32(); // speed_max
                        if (_protocolVersion >= 3) { br.ReadUInt32(); br.ReadUInt32(); } // brightness_min/max
                        br.ReadUInt32(); // colors_min
                        br.ReadUInt32(); // colors_max
                        br.ReadUInt32(); // speed
                        if (_protocolVersion >= 3) br.ReadUInt32(); // brightness
                        br.ReadUInt32(); // direction
                        br.ReadUInt32(); // color_mode
                        ushort mc = br.ReadUInt16();
                        ms.Position += Math.Min(ms.Length - ms.Position, mc * 4L);
                    }

                    ushort numZones = br.ReadUInt16();
                    for (int z = 0; z < numZones; z++)
                    {
                        ReadOrgbString(br); // zone name
                        br.ReadInt32(); // zone type
                        br.ReadUInt32(); // leds_min
                        br.ReadUInt32(); // leds_max
                        br.ReadUInt32(); // leds_count
                        ushort matLen = br.ReadUInt16();
                        ms.Position += Math.Min(ms.Length - ms.Position, matLen);
                    }

                    ushort numLeds = br.ReadUInt16();
                    summary.LedCount = numLeds;
                    for (int l = 0; l < numLeds; l++)
                    {
                        ReadOrgbString(br); // led name
                        br.ReadUInt32(); // led value
                    }

                    if (ms.Position + 2 <= ms.Length)
                    {
                        ushort numColors = br.ReadUInt16();
                        if (numColors > 0 && ms.Position + 4 <= ms.Length)
                        {
                            long sumR = 0, sumG = 0, sumB = 0;
                            int valid = 0;
                            int take = Math.Min((int)numColors, 64);
                            for (int c = 0; c < take && ms.Position + 4 <= ms.Length; c++)
                            {
                                byte r = br.ReadByte();
                                byte g = br.ReadByte();
                                byte b = br.ReadByte();
                                br.ReadByte();
                                sumR += r; sumG += g; sumB += b;
                                valid++;
                            }
                            if (valid > 0)
                            {
                                summary.CurrentColor = Color.FromArgb((int)(sumR / valid), (int)(sumG / valid), (int)(sumB / valid));
                            }
                        }
                    }
                }
            }
            catch { }
            return summary;
        }

        private static string ReadOrgbString(BinaryReader br)
        {
            ushort len = br.ReadUInt16();
            if (len == 0) return "";
            byte[] bytes = br.ReadBytes(len);
            return Encoding.UTF8.GetString(bytes).TrimEnd('\0');
        }

        private void SendPacketLocked(uint devIdx, uint pktId, byte[] payload)
        {
            if (_stream == null) throw new IOException("No stream");
            int len = payload != null ? payload.Length : 0;
            byte[] frame = new byte[16 + len];
            frame[0] = (byte)'O';
            frame[1] = (byte)'R';
            frame[2] = (byte)'G';
            frame[3] = (byte)'B';
            Array.Copy(BitConverter.GetBytes(devIdx), 0, frame, 4, 4);
            Array.Copy(BitConverter.GetBytes(pktId), 0, frame, 8, 4);
            Array.Copy(BitConverter.GetBytes((uint)len), 0, frame, 12, 4);
            if (len > 0) Array.Copy(payload, 0, frame, 16, len);
            _stream.Write(frame, 0, frame.Length);
            _stream.Flush();
        }

        private bool TryReadPacketLocked(out uint devIdx, out uint pktId, out byte[] payload)
        {
            devIdx = 0;
            pktId = 0;
            payload = null;
            byte[] hdr = ReadExactLocked(16);
            if (hdr == null) return false;
            if (hdr[0] != 'O' || hdr[1] != 'R' || hdr[2] != 'G' || hdr[3] != 'B') return false;
            devIdx = BitConverter.ToUInt32(hdr, 4);
            pktId = BitConverter.ToUInt32(hdr, 8);
            uint size = BitConverter.ToUInt32(hdr, 12);
            if (size > 2 * 1024 * 1024) return false;
            payload = size == 0 ? new byte[0] : ReadExactLocked((int)size);
            return payload != null;
        }

        private byte[] ReadExactLocked(int count)
        {
            if (_stream == null) return null;
            byte[] buf = new byte[count];
            int offset = 0;
            while (offset < count)
            {
                int n = _stream.Read(buf, offset, count - offset);
                if (n <= 0) return null;
                offset += n;
            }
            return buf;
        }

        private void DisconnectLocked()
        {
            try { if (_stream != null) _stream.Dispose(); } catch { }
            try { if (_client != null) _client.Close(); } catch { }
            _stream = null;
            _client = null;
        }

        public void Dispose()
        {
            lock (_lock)
            {
                DisconnectLocked();
            }
        }
    }
}
