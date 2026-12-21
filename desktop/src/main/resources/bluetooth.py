"""Bridge paired BlueZ RFCOMM sockets to TransFur's pinned TLS endpoint."""
import socket
import sys
import threading

UUID = "cd354753-655f-40e4-a0dd-b2a3420d930a"


def bridge(peer, server):
    def pump(src, dst):
        try:
            while data := src.recv(65536):
                dst.sendall(data)
        except OSError:
            pass
        finally:
            try:
                dst.shutdown(socket.SHUT_WR)
            except OSError:
                pass

    with peer, server:
        worker = threading.Thread(target=pump, args=(peer, server), daemon=True)
        worker.start()
        pump(server, peer)
        worker.join(timeout=5)


def main(address, port):
    import dbus
    import dbus.service
    from dbus.mainloop.glib import DBusGMainLoop
    from gi.repository import GLib

    DBusGMainLoop(set_as_default=True)
    bus = dbus.SystemBus()
    loop = GLib.MainLoop()
    path = "/app/transfur/Rfcomm"
    owner = bus.get_name_owner("org.bluez")
    profile = "org.bluez.Profile1"
    sockets = {}

    class Profile(dbus.service.Object):
        @dbus.service.method(profile, in_signature="oha{sv}", out_signature="", sender_keyword="sender")
        def NewConnection(self, device, fd, properties, sender=None):
            if sender != owner:
                raise dbus.DBusException("BlueZ required")
            peer = socket.socket(fileno=fd.take())
            try:
                server = socket.create_connection((address, port), timeout=8)
                # Bound the pending TLS data while RFCOMM drains at radio speed.
                server.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 65536)
                server.settimeout(180)
                peer.settimeout(180)
            except OSError:
                peer.close()
                raise
            sockets[device] = peer
            threading.Thread(target=bridge, args=(peer, server), daemon=True).start()

        @dbus.service.method(profile, in_signature="o", out_signature="", sender_keyword="sender")
        def RequestDisconnection(self, device, sender=None):
            if sender == owner and device in sockets:
                sockets.pop(device).close()

        @dbus.service.method(profile, in_signature="", out_signature="", sender_keyword="sender")
        def Release(self, sender=None):
            if sender == owner:
                loop.quit()

    endpoint = Profile(bus, path)
    manager = dbus.Interface(bus.get_object("org.bluez", "/org/bluez"), "org.bluez.ProfileManager1")
    manager.RegisterProfile(path, UUID, {
        "Name": "TransFur", "Role": "server", "Channel": dbus.UInt16(23),
        "RequireAuthentication": dbus.Boolean(True), "RequireAuthorization": dbus.Boolean(True)})
    GLib.io_add_watch(sys.stdin, GLib.IO_HUP | GLib.IO_ERR, lambda *_: loop.quit())
    print("Bluetooth ready", flush=True)
    loop.run()


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]))
