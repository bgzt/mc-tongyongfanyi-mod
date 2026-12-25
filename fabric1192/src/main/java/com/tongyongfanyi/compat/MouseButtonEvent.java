package com.tongyongfanyi.compat;

/** 1.19.2 鼠标事件参数容器（对应 26.x 的同名事件对象）。 */
public record MouseButtonEvent(double x, double y, int button) {
}
