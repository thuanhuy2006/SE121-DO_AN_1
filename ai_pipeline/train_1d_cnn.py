import numpy as np
import pandas as pd
import tensorflow as tf
from tensorflow.keras import layers, models

def build_model(input_shape=(187, 1), num_classes=5):
    model = models.Sequential([
        layers.Input(shape=input_shape),
        layers.Conv1D(32, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(64, kernel_size=5, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.MaxPooling1D(pool_size=2),

        layers.Conv1D(128, kernel_size=3, padding='same', activation='relu'),
        layers.BatchNormalization(),
        layers.GlobalAveragePooling1D(),

        layers.Dense(64, activation='relu'),
        layers.Dropout(0.3),
        layers.Dense(num_classes, activation='softmax')
    ])
    return model

def train(train_csv_path: str, model_save_path: str = "ecg_model.keras"):
    df = pd.read_csv(train_csv_path, header=None)
    X = df.iloc[:, :-1].values.reshape(-1, 187, 1)
    y = df.iloc[:, -1].values

    model = build_model()
    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=0.001),
        loss='sparse_categorical_crossentropy',
        metrics=['accuracy']
    )

    callbacks = [
        tf.keras.callbacks.EarlyStopping(monitor='val_loss', patience=4, restore_best_weights=True)
    ]

    model.fit(X, y, epochs=30, batch_size=64, validation_split=0.2, callbacks=callbacks)
    model.save(model_save_path)
    print(f"Huấn luyện thành công. Đã lưu model tại: {model_save_path}")

if __name__ == "__main__":
    train("mitbih_train.csv")