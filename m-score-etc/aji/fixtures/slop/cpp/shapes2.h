#pragma once
/*! \file shapes2.h
 *  A widget.
 */
#include <string>

#define WIDGET_API __declspec(dllexport)
#define CHECK(x) do { if (!(x)) abort(); } while (0)

enum class Mode : int { Off, On };

union Value {
    int i;
    float f;
};

struct Size {
    int w{0};
    int h = 0;
    int area() const { return w * h; }
};

class WIDGET_API Widget : public Base<int> {
    Q_OBJECT
public:
    explicit Widget(std::string name = {}) : name_(std::move(name)) {}
    virtual ~Widget() {}

    [[nodiscard]] const std::string& name() const { return name_; }

    template <class U>
    U as() const {
        return static_cast<U>(mode_);
    }

    void set(Mode m) override final;

public slots:
    void refresh() {
        if (mode_ == Mode::On) {
            CHECK(name_.size() > 0);
        }
    }

private:
    std::string name_;
    Mode mode_ = Mode::Off;
    std::function<void(int)> cb_ = [this](int v) {
        mode_ = v ? Mode::On : Mode::Off;
    };
};
