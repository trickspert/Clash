package com.sandbox.crhelper.decision

/**
 * Constant-velocity Kalman filter for one axis: state [position, velocity].
 * Two of these (x and y) form the 2-D filter; with diagonal noise the axes are independent,
 * so this is exactly the 4×4 CV filter, without the matrix algebra.
 *
 * @param q white-acceleration noise density (tiles²/s³)
 * @param r measurement noise variance (tiles²)
 */
class KalmanAxis(initialPos: Float, private val q: Float = 4f, private val r: Float = 0.25f) {
    var pos = initialPos.toDouble(); private set
    var vel = 0.0; private set

    // Covariance P = [[p00, p01], [p10, p11]]
    private var p00 = r.toDouble()
    private var p01 = 0.0
    private var p10 = 0.0
    private var p11 = 4.0 // unknown initial velocity: ±2 tiles/s

    fun predict(dtS: Float) {
        if (dtS <= 0f) return
        val dt = dtS.toDouble()
        pos += vel * dt
        // P = F P Fᵀ + Q, F = [[1, dt], [0, 1]]
        val n00 = p00 + dt * (p10 + p01) + dt * dt * p11
        val n01 = p01 + dt * p11
        val n10 = p10 + dt * p11
        val n11 = p11
        val dt2 = dt * dt
        p00 = n00 + q * dt2 * dt2 / 4
        p01 = n01 + q * dt2 * dt / 2
        p10 = n10 + q * dt2 * dt / 2
        p11 = n11 + q * dt2
    }

    fun update(z: Float) {
        val s = p00 + r
        val k0 = p00 / s
        val k1 = p10 / s
        val innov = z - pos
        pos += k0 * innov
        vel += k1 * innov
        val o00 = p00; val o01 = p01
        p00 = (1 - k0) * o00
        p01 = (1 - k0) * o01
        p10 -= k1 * o00
        p11 -= k1 * o01
    }

    val positionVariance get() = p00
}

class Kalman2D(x: Float, y: Float, q: Float = 4f, r: Float = 0.25f) {
    private val kx = KalmanAxis(x, q, r)
    private val ky = KalmanAxis(y, q, r)

    fun predict(dtS: Float) { kx.predict(dtS); ky.predict(dtS) }
    fun update(x: Float, y: Float) { kx.update(x); ky.update(y) }

    val x get() = kx.pos.toFloat()
    val y get() = ky.pos.toFloat()
    val vx get() = kx.vel.toFloat()
    val vy get() = ky.vel.toFloat()
    val speed get() = kotlin.math.hypot(vx, vy)
}
