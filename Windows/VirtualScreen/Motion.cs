using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace VirtualScreen;

/// <summary>Splits the glasses' motion stream into fixed-size records, finding its place again if bytes are lost.</summary>
public sealed class RecordSplitter(Action<byte[]> onRecord)
{
    public const int Size = 134;

    /// <summary>Two marker bytes, then the payload length (128) as a big-endian integer.</summary>
    public static readonly byte[] Header = [0x28, 0x36, 0, 0, 0, 0x80];

    private readonly byte[] _record = new byte[Size];
    private int _filled;

    public long SkippedBytes { get; private set; }

    public void Feed(ReadOnlySpan<byte> data)
    {
        foreach (var b in data)
        {
            _record[_filled++] = b;
            // Drop bytes from the front until what is left could be the start of a record.
            while (_filled > 0 && _filled <= Header.Length && !_record.AsSpan(0, _filled).SequenceEqual(Header.AsSpan(0, _filled)))
            {
                _record.AsSpan(1, --_filled).CopyTo(_record);
                SkippedBytes++;
            }
            if (_filled != Size) continue;
            _filled = 0;
            onRecord(_record);
        }
    }
}

/// <summary>Keeps <see cref="Pose"/> up to date from the glasses until disposed, reconnecting if the link drops.</summary>
public sealed class MotionReader : IDisposable
{
    public static readonly IPEndPoint Glasses = new(IPAddress.Parse("169.254.2.1"), 52998);

    private readonly IPEndPoint _address;
    private readonly CancellationTokenSource _stop = new();
    private volatile Pose? _pose;

    public MotionReader(IPEndPoint? address = null)
    {
        _address = address ?? Glasses;
        new Thread(() => Run(_stop.Token)) { IsBackground = true, Name = "motion-reader", Priority = ThreadPriority.AboveNormal }.Start();
    }

    /// <summary>Null while there is no motion data.</summary>
    public Pose? Pose => _pose;

    private void Run(CancellationToken stop)
    {
        while (!stop.IsCancellationRequested)
        {
            try
            {
                using var socket = Connect(stop);
                using var _ = stop.Register(socket.Dispose);
                var tracker = new HeadTracker();
                var splitter = new RecordSplitter(r =>
                {
                    if (MotionSample.Parse(r) is { } sample) _pose = tracker.Update(sample);
                });
                var buffer = new byte[8192];
                int n;
                while ((n = socket.Receive(buffer)) > 0) splitter.Feed(buffer.AsSpan(0, n));
            }
            catch (Exception e) when (e is SocketException or ObjectDisposedException or OperationCanceledException)
            {
                // Retried below; the control panel shows that there is no motion data.
            }
            _pose = null;
            stop.WaitHandle.WaitOne(1000);
        }
    }

    private Socket Connect(CancellationToken stop)
    {
        var socket = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp) { NoDelay = true, ReceiveTimeout = 2000 };
        try
        {
            // Several network adapters can have 169.254 addresses, so pick the one that belongs to the glasses.
            if (_address.Equals(Glasses) && LocalAddress() is { } local) socket.Bind(new IPEndPoint(local, 0));
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(stop);
            timeout.CancelAfter(3000);
            socket.ConnectAsync(_address, timeout.Token).AsTask().GetAwaiter().GetResult();
            return socket;
        }
        catch
        {
            socket.Dispose();
            throw;
        }
    }

    private static IPAddress? LocalAddress()
    {
        try
        {
            return NetworkInterface.GetAllNetworkInterfaces()
                .Where(i => i.OperationalStatus == OperationalStatus.Up)
                .SelectMany(i => i.GetIPProperties().UnicastAddresses)
                .Select(a => a.Address)
                .FirstOrDefault(a => a.ToString().StartsWith("169.254.2.", StringComparison.Ordinal));
        }
        catch (NetworkInformationException) { return null; }
    }

    public void Dispose() => _stop.Cancel();
}
