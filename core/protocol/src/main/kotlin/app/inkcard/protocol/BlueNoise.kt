package app.inkcard.protocol

import java.util.Base64

/**
 * 64x64 periodic void-and-cluster blue-noise threshold mask (uniformly distributed over 0..255).
 * Returns a cell-center variate in (0, 1) for any pixel coordinate (x, y).
 */
internal object BlueNoiseMask {
    const val SIZE = 64
    private const val MASK = SIZE - 1

    private val variates: FloatArray by lazy {
        val raw = Base64.getDecoder().decode(DATA)
        FloatArray(raw.size) { ((raw[it].toInt() and 0xFF) + 0.5f) / 256f }
    }

    fun at(x: Int, y: Int): Float = variates[((y and MASK) shl 6) or (x and MASK)]

    private val DATA = buildString(5464) {
        append("Gj/XeU2TKfXIou0kmRtazPNPp2o/634S94tDouHFjvgbbegN8yF+XhLMkAOgexlo1wnummHBTs9nMKC9H63l06LzXjHmtVVt")
        append("GUq3a9XqrClwuBP8mF+2TGob7G8TOmSsgD+/WI9D0rBJdyjlUMj/rU3Egj/cMaIVsu0Eb0GGCXEujAS9hwzPnYXlNIkNTXiS")
        append("3SGG1CoM4ZPWMrFNvPAgzAGX1Sx0oQT9ldumujuKEDOXIFqyA3L9fUKSVMvonlvGs2jrRXD5IjzWA1vEozf5AEZjw0p1v0Ik")
        append("pnjOC4x2oEPqYR2r48g0axk3XQxw6V/AefPZLIq8UyPauSuBFTb4R9shlMcsp168dqn/J95mts6f8jeq549k+wVXlvVeL99V")
        append("tnr7Rwxfh8Drfcf0nCeo1D4Ra5vwGOKfag76Y9SvkQ6AVKsQ1UiG7xpNa5EXglQrbhl/BlQWy3K24jUfr9AJiBQ1vWub804i")
        append("qFQVhkjcBFWPuk7JQWQ0icU+p41KIHLK5jr+YHngB5U1475Ay+cQjeux2pv0rjwpiUm/gEWcauyl2IspzxS14UKZ1zK0a4Pl")
        append("IPmtDXvUshLyWtsF6rxeLAG1iR2hMbdo0KENd5wyqsNAWC9oInvhnfESa9z/G8M+Xx5R63w6kXIFvGH8HMg6om81hSfrlUtz")
        append("I4Uwdpo496DFbEbkwk34IFeCLPFfTPx1CM2Ku0TUYBpWz6YAWZIogPjIngSuZcow8YoTdpZP7BPPWN2lXAG/5JzJtFTQEXxM")
        append("GdMulQ9yiqzmRLfZBc4iYqPhFfqWA8SEsi15P7tv2q8KdELdVf4YpFfPQOOwKGO2kgi8PXT+MWZCCvkgarHdj/WkgPBczTsB")
        append("xReQa6d+lb0qgDlvU6kz90bomtcZ7TdSly+5gSaYR+Z/IadbANuG+0d66B3RiRir1HpLi+VDJV84UQi2Kd6aYnf6UyU79RRE")
        append("7laz5yfadWMJiyJcqIIQzuVl9RbUwHAQtDj4j8NwNxqpLGKdSbZYkOgrpcMGn3e642rWeEaqHeovotC141nGbtedCseQEryf")
        append("3bdw9EnCYaQejE2nYTmK3GLLdxtJo8xc2sH2gQvxzj0Oae9XMf/NFasrlxf9hE+9ikUIdRyKqgKEJGlIfPBDI1Y70A8tk/xA")
        append("eskO45QC8yucClPsL+QQmHMEUK42biJ+xrMagJVmS4l19L1dyAZu2hTwXZnVSS3wPMr/rDNfzoj8Fn+s3HICtintRXbGWK1L")
        append("v4PUlreBT/U/jCTH4JKo61SYQ8/iILYDV0IbiznlmjSuf8A3/LNjlrhSjBfZnAGtZ8CbWzzIUt9ekrwwHdZ4Gfc6JF4Ga8Ao")
        append("suueWBZCYQIy+nEJqD3t0pvdqe93siJmUdMmbgyBFtt0DehkuSt55DFJ4gryjRl9qwhr+Z8+5pBqouKu/zvThBVoznr9sNu6")
        append("g9UmwVJ6kTILbSpUFEbG+qQC7Z1Z5MJMNKkngUX2UxrKkiZ6tCyh9zjZT7SIYAfCUBZ4SI0goFfkSDMHiCpwH0ykZof2EmTI")
        append("/Ie815ThhBh4SoW6PqUkjuzLmt0KxI6nc/hd0ENpwUwexoAQKMqkLeu1zg/ac/ACt3al1r5SnerECuQ4tNUnsVsdPHQEWbg5")
        append("5swu3xl19mMEVzxvsV/sPgawGIruBeR2m2byQOFx/UOBYTeeWsMwk80l9mM+8A6MNFmRF0qdgEWa66fD+J8lbpoRYpNR0jaw")
        append("fr77FYozIGvfSMMzqFmTFN0to7yQTxOZ1AKJ5xysTWo8hQyZHKtozXv8p9xg8wDeZxBPLGlE0u9Ow7H+BryQE9kjk1Ho0Z+7")
        append("f5hl3Xomy0C3UwBiINezaCb1ukZt+w/Y7rJQ4XTZKEexH24tunI2w4nPfOKOG64MiipxQYNc6kpwpzfEeQdN/RMq8wxJsf+G")
        append("bu7Jg/Q1fMdUoXUrlcCCnhxgwzCHulfxA9RQyBCPryH6PbUIyPReds3jHKrLF6Mt9WDfG65jjznFWKKE0WcHMawUPZ9Lqgfs")
        append("ORLcyQk+WC93pRD+QQqgcYo9m4HqQtpTlydgnkeCL6U8WpbyMWrRi7gCiEbwLd6obdQ+uSProFbmkdRnGuFgl4OyZU/yqt/F")
        append("6kXSlGfjySLetPccW6MIbRXX7nMevd4B+rUPTHvhRBF4U86ZcboefwDmGF2TOXy+H3Yu/L93KNdH/hyQeyNpAI0lcrMcTY44")
        append("WRVpNMx58sGDTKk15luUToNt0429I5nuxST7MxHRW/dKmHH6xRHgRdBerwuJUa4NxTCi4jnTmE2391c17nqr9cB+peWRIzut")
        append("LMsEi7IT1SrEHTjkBVawYjqka7VOoYs2wa8tg0+pZ48D7jyb2zXzgVx0uAZavhfjfw3MmtYDLmwO1UEBu1HfYvx0V/FDfGen")
        append("55hfpHH9hBTojgfje+4N2x9WzwbcIPUypILIThxsy6Eh2k2I+HCtLmNChxlgu+adTov/YHWhDpO6G5/RJL7/OwdJ8SnARjG7")
        append("1VVAyR88ZKp0541CmnPDVLklYeO1kgVB7ZQUxyQ/jvHGoOmwSoI9yhqsK8Qf7slEh+E6YZEMVYS6bcx9DtucbCd+nWeuiM9F")
        append("lxJm77M32RZx+A96K/pYuGkv42Kj4FEFdyA3bPwkkmjxVnvdPoNpJlIGsXnpyqIo2JAbqlKJ7gGr+hHgLfQCu/szxCJXC4mg")
        append("PdKQqkjRiBfNeaw4ghLPq1zavBPTqArYMLcTmbEI16tuxfkvHEdu9A9bP/nTIWBE0TS5SpBYeCZShaLbeP1l58FTMesJczaj")
        append("80wB/cJqlTP5R32XVXXARIbqbEz5XDTwjUWZXKreizms55dqM7THf5RZc84Ztd6m1WsGRJPJSSgAgrVmmd67YCWXtlohSOIa")
        append("i7MJ7Twn9mGhBsgpiMCeESrUF4DCAF7Ieia+BqFzEeIf8Ami6TJkEz2+8q4vFriZb/MbyyhOFOV+P9OG6p92x2As12fJsH4c")
        append("4jqV2Bs9eOe3ZeRA9jKkFNVShOBB9lWeP7OFYkOAm/WPI1Ry5YNf1qxFjVf+r4/HCe9wEDK4B0LoqYYdnQDZTr14Xa3yZ85S")
        append("hZ0JsHKU5mxC/RpgyYwpv2zaLfnDDrlPdt6cDsxA+Q024LsGezJsSKIpU6nbY/KZGHBJ/FtAjKou/RBJggGjGf4wxVocS74r")
        append("s4+jMK0MeesDT5QdVuEr0AQ6w2GmIZJVfyBk7KTbG/aHudCRRX0oWNC1MMDddPEXVcuP5DW66UTVT3zv0IcP7XkDzm/kUdE7")
        append("pn/Rr2+ji2Wu/4Ev8HDB6anSnClBv1fONmQU9R3Gr4j3C36SESi4aJ5xIsRkkiRzDZclqTegXdhONPJIHJWyYf0WNukGOe8f")
        append("RZQUUNgCRi1qCkyGbw2VegLkgjtu5QQ1TmjqRqbNOeoF1z6kCtlYssth4whq+yWDq2ebvoDuDyqOwV15xk182cRs57mHnrbc")
        append("jPyzyfSs3ke0nlC+mVum3MiYIdhdeI9MsYX2UX3xOYT3QbuL3EXBDMziEidjP8dx4kGeHvitlwpWJaQ7YiN6FF06IloUN2Ue")
        append("+CnWDv8kRHUVrTi3CfQd2i9eE7QtwqAWrCx3VBevc5MvRor8q9qJUK4H14kvXxi89njUCfrPSu7CldaAoOeIx3FajTZ5uZHx")
        append("XYH7bYtTvpxxzpjoaB5MbY0E6M6XNNZV83DGVzQCoR32Y7hI3nHpQowylk++hDKicgfwQM1SLKUL5a7KYt4YMr8FS8wu4D4N")
        append("+iFEetiUzOu6UKYiZuwBpR62DZXQau06hSx1E8GcIbBj4xmpbRPnVh+5ZSZ2BcHxPn0dSACgT9WK3qEbk7Bhf6hZxAU6Xw80")
        append("Zfg9fsVIhWLgfTzpIX+yWsPcpv5YNtJ7B8JZ2SqvjsreRomu6ptnkFXTmvSG6m2qPiZl6ncI58ox64Wg/7Hfe8YMmN8StP42")
        append("y06eZbpI4Q6WGj2PAIbvS6H8PIHrRwF3M53/FUvVNxK8KGmzOCW9Cnr3uFTERiWVUBK2axpSiSSo2lwvcZ8gkwmwKPoHkit1")
        append("9VNu1a9hG70udB+cZcX2YrMMWr+DI637c+EIUtF9WsxLkA82mv1lsnfZQM0v75xHchmM8sFWQdZy5YfIVteqQMq1JulEzZlt")
        append("35HWthY1kiLifdI6bORZiEOmjPkVlvAd37Fr2BiD0gD0Il2TeLsC0ftRsD0F5365XhpAbhiA72AFhZwReCv4ED5cBUrwp1a+")
        append("Spgr8qYCyx3YMWLCR6tmOoQp76hBvS5KhqfmC9dDZzG4JnnPZKUW+DCX7qy/OCGf3zH5W8eMULim6MmGaNN+CPpnEriNTZ5q")
        append("uQ3meCTcA8ehWAt8Xux0n8U3b7EkoN2Em+kNkuAojk2o0FIO4JZvx0x8vzykBtWBH3ItoA8n6DylzUN2I+g5fPJSnTu3jXT+")
        append("Rr3SliGuDOJYF/xRjO1ZFmlGwVU4u23ZAHwriV9F/wq0ZhTdb/M2Y+9Mv/5Bx2yRHIXuwWHPEasqh8wW71YxmBhpNfhQ2Wsn")
        append("kNCCMcINO8qLMKb6gg/xPcJm98WjHNOLKumWJVOyGZ/GC5Fbf6lOu9owUwmoiP5I1gVerG7QD92w6Y0Cxjub9T+0A9tle7P2")
        append("AuRtGNRfn4gfrj8L6X40WahHu33QkEfehDmyFtgf8wFir3vgPydcvGyX+T4hpUuCWSR2tFyCEL91XppK850iVHfNJppLtS7l")
        append("U9ucc02ywvJ1Efo4AexyKV3Tb+kzlno6jvsVlMh1ohrlLn7bvpHxN8KiROImp9RQHe8qvRhB0quTR7fgeQfJbhGBLM4faAOW")
        append("I9hkoVm9Fa35BJ1LuV3N5ErELGb0BNOMQrQXUXYMY9cH9hXKb/4zjt+ofNaOcecz/QtkNI3sRJb9vVv0k+c7yU+sgc0lh+CW")
        append("TsAjiPcKKp8bdKNEr1M28FrLpOw4yyd7mmmIT5cIZLUSPWcHVbcQX4PKnfQeW6sZOakGQ3ypXofsNAtJ9WxDMH1m3Dt3rWrA")
        append("V+3TEd9/uhFzhwBomLD7SbYu6iDAQtiAUsbjo/cumb9QF0Bwudh2zYdp48MVLdIOcLbilMQItc8Q7KUT0k7fkAiFNY9bHpvZ")
        append("KP1J0h5UihfPXNmoe+2eJ/mUMx5/RtEjr+XSpAMwUOYnS5tz3bRJ/pgYXHU1pl//mylWxIweM/JDuWiq6MU9abOUMrjvbzXm")
        append("oUABZjYTWrsDdFy62mjteV2PK1SE+5oOvvMaMlWObCXCQdYe8YoaSoS7cj/7ZaNzySL+Ay539lEJ4Fp9D5XGC3SGt/uR0XDh")
        append("SKrtjhilADf4DGnsxj9psVmN0a33BOCmZOl9sFHTbt84AeiYC7fYDpRVgdFLlRanhcEgqdZFs1b0JcpQKa88mSPHDztRzJLA")
        append("fricHq0S2384CGB7Qr+DOguRLsoEnizCp13MJn1XLUvdsTKjZrzcNe1sQfdjKuGOOaVtF+aACvWGWNx8/2QqTA==")
    }
}
