package com.coollang.tennis.mobile;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class SensorSync {
    private static final UUID SERVICE = UUID.fromString("00000001-0000-1000-8000-00805f9b34fb");
    private static final UUID WRITE_CHARACTERISTIC = UUID.fromString("00000002-0000-1000-8000-00805f9b34fb");
    private static final UUID NOTIFY_CHARACTERISTIC = UUID.fromString("00000003-0000-1000-8000-00805f9b34fb");
    private static final UUID CLIENT_CONFIGURATION = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long CLOCK_UNSET = 0x6b080000L;

    private final Activity activity;

    SensorSync(Activity activity) {
        this.activity = activity;
    }

    static String[] requiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    static boolean hasPermissions(Activity activity) {
        for (String permission : requiredPermissions()) {
            if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    @SuppressLint("MissingPermission")
    void read(boolean batteryOnly, Consumer<String> log, Consumer<Result> completion) {
        new Thread(() -> {
            BluetoothGatt gatt = null;
            try {
                if (!hasPermissions(activity)) {
                    throw new SecurityException("Les permissions Bluetooth ne sont plus autorisées.");
                }
                log.accept("Recherche du capteur KS-TNS2...");
                BluetoothDevice device = findDevice();
                log.accept("Connexion à " + device.getName() + "...");
                GattSession session = new GattSession();
                gatt = connect(device, session);
                session.discover(gatt);
                session.enableNotifications(gatt);

                session.send(gatt, command(0x22));
                byte[] batteryFrame = session.nextFrame(5000, frame -> valid(frame) && frame[1] == 0x22);
                if (batteryFrame == null) log.accept("Aucune réponse batterie du capteur.");
                else log.accept("Batterie : " + (batteryFrame[2] & 0xff) + " (valeur brute).");

                if (batteryOnly) {
                    completion.accept(new Result(null, batteryFrame == null ? "Batterie non reçue." : null));
                    return;
                }

                List<int[]> days = new ArrayList<>();
                session.send(gatt, command(0x23));
                while (true) {
                    byte[] frame = session.nextFrame(10000, f -> valid(f) && f[1] == 0x23);
                    if (frame == null) throw new IllegalStateException("Le capteur n’a pas répondu à la liste des jours.");
                    int state = frame[2] & 0xff;
                    if (state == 1 && u16(frame[3], frame[4]) > 0 && u16(frame[7], frame[8]) > 0) {
                        days.add(new int[]{frame[3] & 0xff, frame[4] & 0xff});
                        log.accept("Jour capteur " + u16(frame[3], frame[4]) + " : " + u16(frame[7], frame[8]) + " coups");
                    }
                    if (state == 3) break;
                }

                List<TennisRepository.Shot> shots = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                for (int[] day : days) {
                    session.send(gatt, command(0x25, day[0], day[1], 0, 0));
                    while (true) {
                        byte[] frame = session.nextFrame(10000, f -> valid(f) && f[1] == 0x25);
                        if (frame == null) throw new IllegalStateException("Délai dépassé pendant la lecture des coups.");
                        int state = frame[2] & 0xff;
                        if (state == 2) break;
                        if (state != 1) continue;
                        TennisRepository.Shot shot = decode(frame, (day[0] << 8) | day[1]);
                        if (shot != null) {
                            String id = shot.ts + "-" + shot.sensorId;
                            if (seen.add(id)) shots.add(shot);
                        }
                    }
                }
                shots.sort((a, b) -> Long.compare(a.ts, b.ts));
                log.accept(shots.size() + " coups valides lus. Envoi vers Google Sheets...");
                completion.accept(new Result(shots, null));
            } catch (Exception error) {
                completion.accept(new Result(null, error.getMessage() == null ? error.toString() : error.getMessage()));
            } finally {
                if (gatt != null) {
                    try {
                        gatt.disconnect();
                        gatt.close();
                    } catch (SecurityException ignored) {
                    }
                }
            }
        }, "coollang-ble-sync").start();
    }

    @SuppressLint("MissingPermission")
    private BluetoothDevice findDevice() throws Exception {
        BluetoothManager manager = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) throw new IllegalStateException("Activez le Bluetooth du téléphone.");
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) throw new IllegalStateException("Le scan Bluetooth LE est indisponible.");
        BlockingQueue<BluetoothDevice> found = new LinkedBlockingQueue<>();
        ScanCallback callback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                BluetoothDevice device = result.getDevice();
                String name = device.getName();
                if (name != null && name.startsWith("KS-TNS2")) found.offer(device);
            }
        };
        scanner.startScan(callback);
        try {
            BluetoothDevice device = found.poll(20, TimeUnit.SECONDS);
            if (device == null) throw new IllegalStateException("Capteur KS-TNS2 introuvable. Réveillez-le puis réessayez.");
            return device;
        } finally {
            scanner.stopScan(callback);
        }
    }

    @SuppressLint("MissingPermission")
    private BluetoothGatt connect(BluetoothDevice device, GattSession session) throws Exception {
        BluetoothGatt gatt = device.connectGatt(activity, false, session.callback, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) throw new IllegalStateException("Impossible de démarrer la connexion Bluetooth.");
        if (!session.connected.await(15, TimeUnit.SECONDS) || session.connectionStatus != BluetoothGatt.GATT_SUCCESS) {
            gatt.close();
            throw new IllegalStateException("Connexion Bluetooth au capteur impossible.");
        }
        return gatt;
    }

    static byte[] command(int... payload) {
        byte[] frame = new byte[20];
        frame[0] = (byte) 0xa8;
        for (int i = 0; i < payload.length && i + 1 < 19; i++) frame[i + 1] = (byte) payload[i];
        int checksum = 0;
        for (int i = 0; i < 19; i++) checksum += frame[i] & 0xff;
        frame[19] = (byte) checksum;
        return frame;
    }

    private static boolean valid(byte[] frame) {
        if (frame.length != 20 || (frame[0] & 0xff) != 0xa8) return false;
        int checksum = 0;
        for (int i = 0; i < 19; i++) checksum += frame[i] & 0xff;
        return (checksum & 0xff) == (frame[19] & 0xff);
    }

    private static TennisRepository.Shot decode(byte[] frame, int day) {
        long ts = ((long) (frame[11] & 0xff) << 24)
                | ((long) (frame[12] & 0xff) << 16)
                | ((long) (frame[13] & 0xff) << 8)
                | (long) (frame[14] & 0xff);
        if (ts == 0xffffffffL || ts == CLOCK_UNSET || ts < 1000000000L) return null;
        TennisRepository.Shot shot = new TennisRepository.Shot(
                ts,
                u16(frame[4], frame[5]),
                u16(frame[6], frame[7]),
                u16(frame[8], frame[9]),
                frame[3] & 0xff,
                frame[16] & 0xff,
                frame[10] & 0xff);
        shot.sensorId = u16(frame[17], frame[18]);
        shot.sensorDay = day;
        return shot;
    }

    private static int u16(byte high, byte low) {
        return ((high & 0xff) << 8) | (low & 0xff);
    }

    static final class Result {
        final List<TennisRepository.Shot> shots;
        final String error;

        Result(List<TennisRepository.Shot> shots, String error) {
            this.shots = shots;
            this.error = error;
        }
    }

    private static final class GattSession {
        final CountDownLatch connected = new CountDownLatch(1);
        final CountDownLatch discovered = new CountDownLatch(1);
        final CountDownLatch descriptorWritten = new CountDownLatch(1);
        final BlockingQueue<byte[]> notifications = new LinkedBlockingQueue<>();
        final BlockingQueue<CountDownLatch> pendingWrites = new LinkedBlockingQueue<>();
        volatile int connectionStatus = BluetoothGatt.GATT_FAILURE;
        volatile BluetoothGattCharacteristic writeCharacteristic;
        volatile BluetoothGattCharacteristic notifyCharacteristic;
        volatile int writeStatus = BluetoothGatt.GATT_FAILURE;

        final BluetoothGattCallback callback = new BluetoothGattCallback() {
            @Override
            @SuppressLint("MissingPermission")
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                connectionStatus = status;
                if (newState == BluetoothProfile.STATE_CONNECTED || newState == BluetoothProfile.STATE_DISCONNECTED) connected.countDown();
                if (newState == BluetoothProfile.STATE_CONNECTED) gatt.discoverServices();
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                connectionStatus = status;
                discovered.countDown();
            }

            @Override
            public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
                connectionStatus = status;
                descriptorWritten.countDown();
            }

            @Override
            public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
                writeStatus = status;
                CountDownLatch latch = pendingWrites.poll();
                if (latch != null) latch.countDown();
            }

            @Override
            public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
                byte[] value = characteristic.getValue();
                if (value != null) notifications.offer(value.clone());
            }

            @Override
            public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] value) {
                if (value != null) notifications.offer(value.clone());
            }
        };

        @SuppressLint("MissingPermission")
        void discover(BluetoothGatt gatt) throws Exception {
            if (!discovered.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Délai dépassé pendant la découverte du capteur.");
            if (connectionStatus != BluetoothGatt.GATT_SUCCESS) throw new IllegalStateException("Échec de la découverte des services du capteur.");
            android.bluetooth.BluetoothGattService service = gatt.getService(SERVICE);
            if (service == null) throw new IllegalStateException("Service Bluetooth du capteur introuvable.");
            writeCharacteristic = service.getCharacteristic(WRITE_CHARACTERISTIC);
            notifyCharacteristic = service.getCharacteristic(NOTIFY_CHARACTERISTIC);
            if (writeCharacteristic == null || notifyCharacteristic == null) {
                throw new IllegalStateException("Caractéristiques de communication du capteur introuvables.");
            }
        }

        @SuppressLint("MissingPermission")
        void enableNotifications(BluetoothGatt gatt) throws Exception {
            if (!gatt.setCharacteristicNotification(notifyCharacteristic, true)) {
                throw new IllegalStateException("Impossible d’activer les notifications du capteur.");
            }
            BluetoothGattDescriptor descriptor = notifyCharacteristic.getDescriptor(CLIENT_CONFIGURATION);
            if (descriptor == null) throw new IllegalStateException("Descripteur de notification du capteur introuvable.");
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            } else {
                descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                gatt.writeDescriptor(descriptor);
            }
            if (!descriptorWritten.await(5, TimeUnit.SECONDS) || connectionStatus != BluetoothGatt.GATT_SUCCESS) {
                throw new IllegalStateException("Impossible d’activer les notifications Bluetooth.");
            }
        }

        @SuppressLint("MissingPermission")
        void send(BluetoothGatt gatt, byte[] data) throws Exception {
            CountDownLatch written = new CountDownLatch(1);
            pendingWrites.offer(written);
            if (Build.VERSION.SDK_INT >= 33) {
                int result = gatt.writeCharacteristic(writeCharacteristic, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                if (result != BluetoothGatt.GATT_SUCCESS) {
                    pendingWrites.remove(written);
                    throw new IllegalStateException("Le capteur a refusé la commande Bluetooth.");
                }
            } else {
                writeCharacteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                writeCharacteristic.setValue(data);
                if (!gatt.writeCharacteristic(writeCharacteristic)) {
                    pendingWrites.remove(written);
                    throw new IllegalStateException("Impossible d’envoyer une commande au capteur.");
                }
            }
            if (!written.await(5, TimeUnit.SECONDS) || writeStatus != BluetoothGatt.GATT_SUCCESS) {
                throw new IllegalStateException("Le capteur n’a pas confirmé la commande Bluetooth.");
            }
        }

        byte[] nextFrame(long timeoutMs, java.util.function.Predicate<byte[]> predicate) throws Exception {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (true) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) return null;
                byte[] frame = notifications.poll(remaining, TimeUnit.MILLISECONDS);
                if (frame == null) return null;
                if (valid(frame) && predicate.test(frame)) return frame;
            }
        }
    }
}
