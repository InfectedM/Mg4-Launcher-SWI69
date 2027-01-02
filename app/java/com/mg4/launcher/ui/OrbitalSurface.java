package com.mg4.launcher.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import com.mg4.launcher.svc.Weather;
import java.util.Random;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;

/** A single landscape across the cockpit. The car anchors the horizon, never its clipping bounds. */
final class OrbitalSurface {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] ridges = new Path[5];
    private final Rect anchor = new Rect(), card = new Rect();
    private final Theme theme;
    private int width, height;
    private float cx, cy, radius;
    private Shader sky, sunlight, sun, ground, cloudShade, detailShade;
    private final int[] ridgeColors = new int[ridges.length];
    private final Path clouds = new Path(), details = new Path();
    private int condition = Weather.NONE, elevation = Integer.MIN_VALUE;
    private boolean night, overcast, snow, rain;
    private float sunY, horizon;

    // Keep an explicit light/dark theme readable even when it differs from solar time.
    boolean conditions(int weather, double degrees) {
        int angle = Double.isNaN(degrees) ? (theme.day ? 25 : -12) : (int) Math.round(degrees);
        angle = Math.max(-12, Math.min(30, angle));
        if (condition == weather && elevation == angle) return false;
        condition = weather;
        elevation = angle;
        if (!anchor.isEmpty()) atmosphere();
        return true;
    }

    /** Area of the see-through media panel: no rain, snow or stars there, they would run into the text. */
    boolean keepClear(Rect area) {
        if (card.equals(area)) return false;
        card.set(area);
        return true;
    }

    private static int mix(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) * (1-t) + Color.red(b) * t),
                Math.round(Color.green(a) * (1-t) + Color.green(b) * t),
                Math.round(Color.blue(a) * (1-t) + Color.blue(b) * t));
    }

    private void atmosphere() {
        boolean day = theme.day;
        night = elevation < -5;
        float warmth = Math.max(0, 1 - Math.abs(elevation - 2) / 14f);
        if (condition == Weather.HOT && !night) warmth = Math.max(.55f, warmth);
        rain = condition == Weather.RAIN || condition == Weather.STORM;
        snow = condition == Weather.SNOW;
        boolean fog = condition == Weather.FOG;
        overcast = rain || snow || fog || condition == Weather.CLOUDY;
        boolean storm = condition == Weather.STORM;
        boolean ice = snow || condition == Weather.FROST;
        float cover = overcast ? 1 : condition == Weather.PARTLY ? .36f : 0;
        int top = day ? (night ? 0xffb5c5df : 0xffadd6f3) : (night ? 0xff060f21 : 0xff10263c);
        int middle = day ? 0xffdcecf8 : 0xff193352;
        int low = day ? 0xfffff3dd : 0xff395477;
        top = mix(top, day ? 0xffc7cde9 : 0xff211c3e, warmth);
        middle = mix(middle, day ? 0xffffdfcd : 0xff382841, warmth);
        low = mix(low, day ? 0xffffb589 : 0xffbd6460, warmth);
        top = mix(top, day ? (storm ? 0xff92a7bf : 0xffb1c4d5) : 0xff101929, cover);
        middle = mix(middle, day ? 0xffd0dce5 : 0xff233349, cover);
        low = mix(low, day ? 0xffeef3f6 : 0xff425367, cover);
        if (ice || fog) {
            top = mix(top, day ? 0xffe6f4fb : 0xff385268, .54f);
            low = day ? 0xfffaffff : 0xff557085;
        }
        sky = new LinearGradient(0, 0, 0, horizon, new int[]{top, middle, low},
                new float[]{0, .64f, 1}, Shader.TileMode.CLAMP);
        sunY = cy - radius * (night ? .42f : .012f * elevation);
        int glow = night || ice ? 0xff9edbff : mix(0xffffebbb, 0xffff9459, warmth);
        sunlight = new RadialGradient(cx, sunY, Math.max(radius * 3.4f, 1),
                (glow & 0xffffff) | (day ? 0xb0000000 : 0x38000000), glow & 0xffffff, Shader.TileMode.CLAMP);
        sun = new LinearGradient(0, sunY - radius, 0, sunY + radius,
                night ? 0xfff5faff : day ? 0xfffff9da : 0xffdfb495,
                night ? 0xff93b2da : day ? 0xffffab65 : 0xff9d5866, Shader.TileMode.CLAMP);
        for (int i = 0; i < ridges.length; i++) {
            int color = day ? Color.rgb(181 - i * 16, 198 - i * 12, 217 - i * 8)
                    : Color.rgb(53 - i * 11, 72 - i * 13, 106 - i * 17);
            color = mix(color, day ? 0xffcb8184 : 0xff9e4b62, warmth * (1-cover) * (.55f-i*.11f));
            ridgeColors[i] = mix(color, low, fog ? .88f - i*.1f : ice ? .46f : .1f);
        }
        buildSkyDetails();
    }

    private void buildSkyDetails() {
        clouds.rewind();
        details.rewind();
        Random random = new Random(69);
        if ((overcast && condition != Weather.FOG) || condition == Weather.PARTLY || condition == Weather.WIND) {
            float base = cy - radius * .55f;
            cloudShade = new LinearGradient(0, base - radius, 0, base + radius,
                    theme.day ? 0x00ffffff : 0x0099b7dc, theme.day ? 0x96ffffff : 0x4099b7dc, Shader.TileMode.CLAMP);
            for (int i = 0; i < 3; i++) {
                float y = base + (i-1)*radius*.56f;
                clouds.moveTo(0, y);
                for (int x = 0; x < width; x += height / 2 + 1) {
                    float lift = radius * (.15f + random.nextFloat() * .62f);
                    clouds.cubicTo(x + height*.12f, y-lift, x + height*.28f, y+lift*.4f, x + height*.5f, y);
                }
                clouds.lineTo(width, y + radius*.17f);
                clouds.lineTo(0, y + radius*.05f);
                clouds.close();
            }
        }
        if (!rain && !snow && (!night || overcast)) return;
        // Keep precipitation and stars below the instruments, fading in towards the horizon.
        int tint = rain ? (theme.day ? 0x56426385 : 0x54bedfff) : 0xaeffffff;
        detailShade = new LinearGradient(0, anchor.top - radius*.35f, 0, horizon,
                tint & 0x00ffffff, tint, Shader.TileMode.CLAMP);
        int count = condition == Weather.STORM ? 530 : rain || snow ? 330 : 145;
        for (int i = 0; i < count; i++) {
            float x = random.nextFloat()*width;
            float y = anchor.top - radius*.35f + random.nextFloat() * (horizon - anchor.top + radius*(rain || snow ? 1.35f : .35f));
            float size = height * (.001f + .002f * random.nextFloat());
            if (rain) {
                details.moveTo(x, y);
                details.rLineTo(-size*3, size*8);
            } else {
                details.addCircle(x, y, snow ? size*1.6f : size, Path.Direction.CW);
            }
        }
    }

    OrbitalSurface(Theme theme) {
        this.theme = theme;
        for (int i = 0; i < ridges.length; i++) ridges[i] = new Path();
    }

    boolean layout(int w, int h, Rect car) {
        if (width == w && height == h && anchor.equals(car)) return false;
        width = w;
        height = h;
        anchor.set(car);
        if (w <= 0 || h <= 0 || car.isEmpty()) return true;
        float model = CarView.photoScale(car.width(), car.height()) * 360;
        cx = car.exactCenterX() + .03f * car.width();
        cy = car.top + .48f * car.height() - .22f * model;
        radius = Math.min(model * .54f, car.height() * .39f);
        horizon = cy + .18f * model;
        atmosphere();
        // Keep the ground quiet under the wheels and the tyre pressure readings.
        ground = new LinearGradient(0, horizon, 0, horizon + model * .68f,
                new int[]{theme.bg & 0x00ffffff, (theme.bg & 0x00ffffff) | 0x99000000, theme.bg},
                new float[]{0, .56f, 1}, Shader.TileMode.CLAMP);
        for (int i = 0; i < ridges.length; i++) {
            Path ridge = ridges[i];
            ridge.rewind();
            ridge.moveTo(0, h);
            for (int x = 0; x < w + 4; x += 4) {
                double u = (x - cx) / h;
                double valley = .16 * Math.min(1, Math.abs(u) * 2.4);
                double wave = Math.sin(12 * u + i * 1.8) * .044 + Math.cos(24 * u + i) * .023
                        + Math.sin(64 * u + i * 8) * .008;
                ridge.lineTo(x, (float) (horizon + model * (.12 * i - valley + wave)));
            }
            ridge.lineTo(w, h);
            ridge.close();
        }
        return true;
    }

    void draw(Canvas canvas) {
        if (anchor.isEmpty() || sky == null) return;
        paint.setShader(sky);
        canvas.drawRect(0, 0, width, height, paint);
        if (!overcast) {
            paint.setShader(sunlight);
            canvas.drawRect(0, 0, width, height, paint);
            paint.setShader(sun);
            canvas.drawCircle(cx, sunY, night ? radius*.68f : radius, paint);
        }
        if (!clouds.isEmpty()) {
            paint.setShader(cloudShade);
            canvas.drawPath(clouds, paint);
        }
        paint.setShader(null);
        for (int i = 0; i < ridges.length; i++) {
            paint.setColor(ridgeColors[i]);
            canvas.drawPath(ridges[i], paint);
        }
        if (!details.isEmpty()) {
            canvas.save();
            canvas.clipOutRect(card);
            paint.setShader(detailShade);
            if (rain) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1, height*.002f));
            }
            canvas.drawPath(details, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.restore();
        }
        paint.setShader(ground);
        canvas.drawRect(0, 0, width, height, paint);
    }
}
