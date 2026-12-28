package app.ojapp

import android.car.Car
import android.car.VehiclePropertyIds
import android.car.hardware.CarPropertyValue
import android.car.hardware.property.CarPropertyManager
import android.content.Context

/** Optional android.car library. The caller keeps CAN speed when this service is unavailable. */
internal object VhalSpeed {
    fun start(ctx: Context, onSpeed: (Double, Long) -> Unit): () -> Unit {
        val car = Car.createCar(ctx) ?: error("No Car service")
        try {
            val manager = car.getCarManager(Car.PROPERTY_SERVICE) as CarPropertyManager
            val callback = object : CarPropertyManager.CarPropertyEventCallback {
                override fun onChangeEvent(value: CarPropertyValue<*>) {
                    if (value.status != CarPropertyValue.STATUS_AVAILABLE) return
                    val mps = (value.value as? Number)?.toDouble() ?: return
                    onSpeed(mps * 3.6, value.timestamp / 1_000_000)
                }
                override fun onErrorEvent(propId: Int, zone: Int) {}
            }
            check(manager.registerCallback(callback, VehiclePropertyIds.PERF_VEHICLE_SPEED, 10f))
            return { try { manager.unregisterCallback(callback) } finally { car.disconnect() } }
        } catch (error: Throwable) {
            car.disconnect()
            throw error
        }
    }
}
