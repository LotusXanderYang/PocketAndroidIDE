// 在这里修改颜色，主标签会自动调用 showStep。
void showStep(unsigned step) {
    constexpr uint8_t colors[][3] = {
        {28, 0, 0}, {0, 28, 0}, {0, 0, 28}
    };
    const auto &rgb = colors[step % 3];
    rgbLedWrite(kRgbPin, rgb[0], rgb[1], rgb[2]);
}
